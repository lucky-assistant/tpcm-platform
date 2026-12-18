package com.acjs.tpcm.framework.security.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 当前登录认证主体模型（承载会话状态与 RBAC 角色权限集合）
 * <p>
 * 特别编码防坑说明：
 * Spring Security 接口 {@link UserDetails#getUsername()} 命名源于英文习惯的登录账号凭证（Principal），
 * 在本系统中对应数据库字段 {@code user_account}（唯一登录账号，如 "admin"）；
 * 而中文真实姓名/显示名存储在 {@code userName} 字段中（对应数据库字段 {@code user_name}，如 "超级管理员"），切勿混淆！
 * </p>
 */
public class LoginUser implements UserDetails {

    /** 内置创世超级管理员登录账号（L0 唯一最高权，不可删除、不可停用、不可被任何管理员改权） */
    public static final String BUILTIN_SUPER_ADMIN_ACCOUNT = "admin";
    public static final String SUPER_ADMIN_ROLE = "super_admin";
    public static final String SYS_ADMIN_ROLE = "sys_admin";
    public static final String SEC_ADMIN_ROLE = "sec_admin";
    public static final String AUD_ADMIN_ROLE = "aud_admin";
    public static final String ALL_PERMISSION_WILDCARD = "*:*:*";

    /**
     * 专职安全授权官核心权限集合（与内置 sec_admin 的角色治理与用户赋权核心能力对齐）。
     * <p>
     * 契约：非超管账号只要持有内置 {@code sec_admin} 角色，或其自定义角色被完整授予本集合内全部权限码，
     * 即可获得与 {@code sec_admin} 一致的“全菜单授权官”能力（仍受自身 dataScope、超管硬隔离与内置角色保护约束）；
     * 仅持有其中部分权限的普通管理员仍严格按自身 permCodes 子集收敛，无法自行拼装出授权官角色。
     * </p>
     */
    public static final Set<String> SECURITY_GRANT_CORE_PERMS = Set.of(
            "sys:role:view",
            "sys:role:create",
            "sys:role:update",
            "sys:role:delete",
            "sys:role:grant",
            "sys:user:assign-role"
    );

    private Long userId;
    private Long deptId;
    private String userAccount;
    private String userName;
    private String tokenId;
    private String loginIp;
    private LocalDateTime loginTime;

    /**
     * 是否需要强制修改密码（首次登录、管理员重置后、或密码超出有效周期时为 true）
     * 当此标记为 true 时，过滤器仅放行修改个人密码、查询当前人信息与登出接口，拦截其余一切业务接口！
     */
    private boolean passwordChangeRequired;

    /**
     * 是否开启活跃请求自动顺延 Token 有效期
     */
    private boolean idleRenewalEnabled;

    /**
     * 配置的会话空闲有效分钟数
     */
    private int expireMinutes;

    /**
     * 配置的会话绝对最大在线分钟数（0 表示不限制绝对上限，仅受空闲有效时长控制）
     */
    private int absoluteExpireMinutes;

    /**
     * 绝对最大在线截止时间戳（毫秒，签发会话时固定，滑动空闲续期不修改此值；0 表示不限制）
     */
    private long absoluteExpireAtMillis;

    private Set<String> roleCodes = new HashSet<>();
    private Set<String> permCodes = new HashSet<>();

    /**
     * L2 行级数据权限快照（登录时按角色 data_scope 并集预计算，查询期 O(1) 生效；默认 Fail-Closed）
     */
    private boolean dataScopeAll = false;
    private boolean dataScopeSelfOnly = false;
    private Set<Long> dataScopeDeptIds = new HashSet<>();

    public LoginUser() {
    }

    /**
     * 判断当前登录用户是否拥有超级管理员角色（涵盖 L0 创世超管与 L1 自定义超管）。
     */
    @JsonIgnore
    public boolean isSuperAdmin() {
        return roleCodes != null && roleCodes.contains(SUPER_ADMIN_ROLE);
    }

    /**
     * 判断当前登录用户是否为内置创世超级管理员（L0 唯一最高权）。
     * <p>
     * 不变量：必须同时满足“登录账号为内置 admin”且“当前会话持有 super_admin 角色”，
     * 防止历史脏数据或异常配置下仅凭账号名绕过角色校验。
     * </p>
     */
    @JsonIgnore
    public boolean isBuiltinSuperAdmin() {
        return isSuperAdmin() && BUILTIN_SUPER_ADMIN_ACCOUNT.equalsIgnoreCase(userAccount);
    }

    /**
     * 判断当前登录用户是否为自定义超级管理员（L1：持有 super_admin 角色但非内置 admin）。
     * <p>
     * 契约：自定义超管仅可管理自身基础信息及普通管理员/用户权限，严禁操作创世超管或其他自定义超管，
     * 也不允许对外分配或剥离 super_admin 角色。
     * </p>
     */
    @JsonIgnore
    public boolean isCustomSuperAdmin() {
        return isSuperAdmin() && !isBuiltinSuperAdmin();
    }

    /**
     * 判断当前登录用户是否拥有系统管理员角色（三员之一）
     */
    @JsonIgnore
    public boolean isSysAdmin() {
        return roleCodes != null && roleCodes.contains(SYS_ADMIN_ROLE);
    }

    /**
     * 判断当前登录用户是否拥有安全保密管理员角色（三员之一）
     */
    @JsonIgnore
    public boolean isSecAdmin() {
        return roleCodes != null && roleCodes.contains(SEC_ADMIN_ROLE);
    }

    /**
     * 判断当前登录用户是否为专职安全授权官（非超管，且持有内置 sec_admin 角色或完整拥有角色治理与用户赋权核心权限）。
     * <p>
     * 契约与权限边界：
     * 1. 在角色授权域内，专职授权官（含被授予同等授权核心菜单的自定义角色）可查看全量启用菜单并为自定义角色分配全量菜单权限，
     *    并在自身 {@code dataScope} 上限内将非超管角色分配给普通用户；
     * 2. 仍严格受限于：不可查看/操作创世超管与自定义超管账号、不可查看/修改/分配 {@code super_admin} 角色、
     *    不可修改 4 个系统内置角色定义、不可超出自身 {@code dataScope} 数据范围、不可修改自身角色；
     * 3. 不满足本条件的其余普通管理员一律严格按自身当前 {@code permCodes} 与 {@code dataScope} 子集收敛。
     * </p>
     */
    @JsonIgnore
    public boolean isSecurityGrantAdmin() {
        if (isSuperAdmin()) {
            return false;
        }
        if (isSecAdmin()) {
            return true;
        }
        return permCodes != null && permCodes.containsAll(SECURITY_GRANT_CORE_PERMS);
    }

    /**
     * 判断当前登录用户是否拥有安全审计员角色（三员之一）
     */
    @JsonIgnore
    public boolean isAudAdmin() {
        return roleCodes != null && roleCodes.contains(AUD_ADMIN_ROLE);
    }

    /**
     * Spring Security 标准接口：返回唯一登录账号（即 userAccount，非中文姓名 userName！）
     */
    @Override
    @JsonIgnore
    public String getUsername() {
        return this.userAccount;
    }

    @Override
    @JsonIgnore
    public String getPassword() {
        return "";
    }

    @Override
    @JsonIgnore
    public Collection<? extends GrantedAuthority> getAuthorities() {
        if (permCodes == null || permCodes.isEmpty()) {
            return Collections.emptyList();
        }
        return permCodes.stream()
                .filter(p -> p != null && !p.isBlank())
                .map(SimpleGrantedAuthority::new)
                .collect(Collectors.toSet());
    }

    @Override
    @JsonIgnore
    public boolean isAccountNonExpired() {
        return true;
    }

    @Override
    @JsonIgnore
    public boolean isAccountNonLocked() {
        return true;
    }

    @Override
    @JsonIgnore
    public boolean isCredentialsNonExpired() {
        return true;
    }

    @Override
    @JsonIgnore
    public boolean isEnabled() {
        return true;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public Long getDeptId() {
        return deptId;
    }

    public void setDeptId(Long deptId) {
        this.deptId = deptId;
    }

    public String getUserAccount() {
        return userAccount;
    }

    public void setUserAccount(String userAccount) {
        this.userAccount = userAccount;
    }

    public String getUserName() {
        return userName;
    }

    public void setUserName(String userName) {
        this.userName = userName;
    }

    public String getTokenId() {
        return tokenId;
    }

    public void setTokenId(String tokenId) {
        this.tokenId = tokenId;
    }

    public String getLoginIp() {
        return loginIp;
    }

    public void setLoginIp(String loginIp) {
        this.loginIp = loginIp;
    }

    public LocalDateTime getLoginTime() {
        return loginTime;
    }

    public void setLoginTime(LocalDateTime loginTime) {
        this.loginTime = loginTime;
    }

    public boolean isPasswordChangeRequired() {
        return passwordChangeRequired;
    }

    public void setPasswordChangeRequired(boolean passwordChangeRequired) {
        this.passwordChangeRequired = passwordChangeRequired;
    }

    public boolean isIdleRenewalEnabled() {
        return idleRenewalEnabled;
    }

    public void setIdleRenewalEnabled(boolean idleRenewalEnabled) {
        this.idleRenewalEnabled = idleRenewalEnabled;
    }

    public int getExpireMinutes() {
        return expireMinutes;
    }

    public void setExpireMinutes(int expireMinutes) {
        this.expireMinutes = expireMinutes;
    }

    public int getAbsoluteExpireMinutes() {
        return absoluteExpireMinutes;
    }

    public void setAbsoluteExpireMinutes(int absoluteExpireMinutes) {
        this.absoluteExpireMinutes = absoluteExpireMinutes;
    }

    public long getAbsoluteExpireAtMillis() {
        return absoluteExpireAtMillis;
    }

    public void setAbsoluteExpireAtMillis(long absoluteExpireAtMillis) {
        this.absoluteExpireAtMillis = absoluteExpireAtMillis;
    }

    public Set<String> getRoleCodes() {
        return roleCodes;
    }

    public void setRoleCodes(Set<String> roleCodes) {
        this.roleCodes = roleCodes;
    }

    public Set<String> getPermCodes() {
        return permCodes;
    }

    public void setPermCodes(Set<String> permCodes) {
        this.permCodes = permCodes;
    }

    public boolean isDataScopeAll() {
        return dataScopeAll;
    }

    public void setDataScopeAll(boolean dataScopeAll) {
        this.dataScopeAll = dataScopeAll;
    }

    public boolean isDataScopeSelfOnly() {
        return dataScopeSelfOnly;
    }

    public void setDataScopeSelfOnly(boolean dataScopeSelfOnly) {
        this.dataScopeSelfOnly = dataScopeSelfOnly;
    }

    public Set<Long> getDataScopeDeptIds() {
        return dataScopeDeptIds;
    }

    public void setDataScopeDeptIds(Set<Long> dataScopeDeptIds) {
        this.dataScopeDeptIds = dataScopeDeptIds;
    }
}
