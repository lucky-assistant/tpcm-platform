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

    public static final String SUPER_ADMIN_ROLE = "super_admin";
    public static final String SYS_ADMIN_ROLE = "sys_admin";
    public static final String SEC_ADMIN_ROLE = "sec_admin";
    public static final String AUD_ADMIN_ROLE = "aud_admin";
    public static final Set<String> TRI_SEPARATION_ROLES = Set.of(SYS_ADMIN_ROLE, SEC_ADMIN_ROLE, AUD_ADMIN_ROLE);
    public static final String ALL_PERMISSION_WILDCARD = "*:*:*";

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
     * 判断当前登录用户是否拥有超级管理员角色
     */
    @JsonIgnore
    public boolean isSuperAdmin() {
        return roleCodes != null && roleCodes.contains(SUPER_ADMIN_ROLE);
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
     * 判断当前登录用户是否拥有安全审计员角色（三员之一）
     */
    @JsonIgnore
    public boolean isAudAdmin() {
        return roleCodes != null && roleCodes.contains(AUD_ADMIN_ROLE);
    }

    /**
     * 判断是否为纯系统管理员（非超级管理员）
     */
    @JsonIgnore
    public boolean isOnlySysAdmin() {
        return !isSuperAdmin() && isSysAdmin();
    }

    /**
     * 判断是否为纯安全保密管理员（非超级管理员）
     */
    @JsonIgnore
    public boolean isOnlySecAdmin() {
        return !isSuperAdmin() && isSecAdmin();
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
