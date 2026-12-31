package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.acjs.tpcm.common.crypto.DigestUtils;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.framework.audit.AuditContext;
import com.acjs.tpcm.common.model.PageResult;
import com.acjs.tpcm.common.utils.DateTimeUtils;
import com.acjs.tpcm.common.utils.RegexUtils;
import com.acjs.tpcm.common.utils.StringUtils;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.orm.TransactionUtils;
import com.acjs.tpcm.framework.security.manager.DataScopeHelper;
import com.acjs.tpcm.framework.security.manager.SecurityContextUtils;
import com.acjs.tpcm.framework.security.manager.ServerCryptoService;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.system.domain.dto.ProfileUpdateDTO;
import com.acjs.tpcm.system.domain.dto.UserQueryDTO;
import com.acjs.tpcm.system.domain.dto.UserResetPwdDTO;
import com.acjs.tpcm.system.domain.dto.UserSaveDTO;
import com.acjs.tpcm.system.domain.entity.SysDept;
import com.acjs.tpcm.system.domain.entity.SysRole;
import com.acjs.tpcm.system.domain.entity.SysUser;
import com.acjs.tpcm.system.domain.entity.SysUserRole;
import com.acjs.tpcm.system.domain.vo.UserExportExcelVO;
import com.acjs.tpcm.system.domain.vo.UserVO;
import com.acjs.tpcm.system.mapper.SysRoleMapper;
import com.acjs.tpcm.system.mapper.SysUserMapper;
import com.acjs.tpcm.system.mapper.SysUserRoleMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 系统用户管理核心业务服务。
 * <p>
 * 三层权限分级与防越权不变量（Fail-Closed）：
 * 1. L0 内置创世超管（{@code admin}）：全站唯一最高权，可见并管理全部自定义超管与普通管理员，
 *    唯一可分配 {@code super_admin} 角色；{@code admin} 自身账号受不可变保护，任何管理员均不可在用户管理中改权、停用、重置密码、踢下线或删除；
 * 2. L1 自定义超管（持有 {@code super_admin} 但非 {@code admin}）：仅可见并管理自身基础信息与普通管理员/用户，
 *    严禁查看或操作创世超管及其他自定义超管，禁止修改自身角色或对外分配 {@code super_admin}；
 * 3. L2 普通管理员（含三员与自定义管理员）：仅可操作数据范围与角色权限均不超过自身上限的账号，
 *    无论是否具备 {@code sys:user:assign-role} 权限均禁止通过改密/删号/编辑操纵更高权限账号，且禁止修改自身角色或重置自身密码。
 * </p>
 */
@Service
public class SysUserService {

    private static final Logger log = LoggerFactory.getLogger(SysUserService.class);

    public static final String BUILTIN_ADMIN_ACCOUNT = LoginUser.BUILTIN_SUPER_ADMIN_ACCOUNT;
    public static final String BUILTIN_SYSADMIN_ACCOUNT = "sysadmin";
    public static final String BUILTIN_SECADMIN_ACCOUNT = "secadmin";
    public static final String BUILTIN_AUDADMIN_ACCOUNT = "audadmin";
    public static final String PERM_ASSIGN_ROLE = "sys:user:assign-role";
    public static final Set<String> BUILTIN_PROTECTED_ACCOUNTS = Set.of(
            BUILTIN_ADMIN_ACCOUNT, BUILTIN_SYSADMIN_ACCOUNT, BUILTIN_SECADMIN_ACCOUNT, BUILTIN_AUDADMIN_ACCOUNT);
    public static final Map<String, String> BUILTIN_ACCOUNT_REQUIRED_ROLE = Map.of(
            BUILTIN_ADMIN_ACCOUNT, LoginUser.SUPER_ADMIN_ROLE,
            BUILTIN_SYSADMIN_ACCOUNT, LoginUser.SYS_ADMIN_ROLE,
            BUILTIN_SECADMIN_ACCOUNT, LoginUser.SEC_ADMIN_ROLE,
            BUILTIN_AUDADMIN_ACCOUNT, LoginUser.AUD_ADMIN_ROLE);

    public static boolean isBuiltinProtectedAccount(String account) {
        return account != null && BUILTIN_PROTECTED_ACCOUNTS.contains(account.trim().toLowerCase(Locale.ROOT));
    }

    private final SysUserMapper userMapper;
    private final SysRoleMapper roleMapper;
    private final SysUserRoleMapper userRoleMapper;
    private final SysDeptService deptService;
    private final SysRolePermService rolePermService;
    private final ServerCryptoService serverCryptoService;
    private final TokenSessionManager tokenSessionManager;
    private final RedisUtils redisUtils;
    private final SysConfigService configService;

    public SysUserService(
            SysUserMapper userMapper,
            SysRoleMapper roleMapper,
            SysUserRoleMapper userRoleMapper,
            SysDeptService deptService,
            SysRolePermService rolePermService,
            ServerCryptoService serverCryptoService,
            TokenSessionManager tokenSessionManager,
            RedisUtils redisUtils,
            SysConfigService configService) {
        this.userMapper = userMapper;
        this.roleMapper = roleMapper;
        this.userRoleMapper = userRoleMapper;
        this.deptService = deptService;
        this.rolePermService = rolePermService;
        this.serverCryptoService = serverCryptoService;
        this.tokenSessionManager = tokenSessionManager;
        this.redisUtils = redisUtils;
        this.configService = configService;
    }

    /**
     * 校验明文密码复杂度策略（不含账号上下文）。
     */
    public static void validatePasswordComplexity(String plainPassword) {
        validatePasswordComplexity(plainPassword, null);
    }

    /**
     * 校验明文密码复杂度策略（8~32 位可见 ASCII，含大小写字母、数字与特殊符号，且不得包含登录账号）。
     */
    public static void validatePasswordComplexity(String plainPassword, String userAccount) {
        String error = RegexUtils.checkStrongPassword(plainPassword, userAccount);
        if (error != null) {
            throw new BizException(error);
        }
    }

    /**
     * 分页查询用户列表（自动挂载行级数据权限及 L0/L1/L2 可见性隔离）。
     */
    public PageResult<UserVO> pageUsers(UserQueryDTO query) {
        LambdaQueryWrapper<SysUser> wrapper = buildUserQueryWrapper(query);
        Page<SysUser> page = userMapper.selectPage(
                new Page<>(query.safePageNum(), query.safePageSize()), wrapper);
        List<UserVO> records = convertToUserVOs(page.getRecords());
        return PageResult.of(records, page.getTotal(), page.getCurrent(), page.getSize());
    }

    /**
     * 查询待导出的用户台账列表（单次上限 5000 条，复用与分页一致的数据权限隔离口径）。
     */
    public List<UserExportExcelVO> listUsersForExport(UserQueryDTO query) {
        Page<SysUser> exportPage = new Page<>(1, 5000, false);
        exportPage.setMaxLimit(5000L);
        Page<SysUser> page = userMapper.selectPage(exportPage, buildUserQueryWrapper(query));
        List<UserVO> voList = convertToUserVOs(page.getRecords());
        return voList.stream().map(u -> {
            UserExportExcelVO ex = new UserExportExcelVO();
            ex.setUserAccount(u.getUserAccount());
            ex.setUserName(u.getUserName());
            ex.setDeptName(u.getDeptName() == null ? "-" : u.getDeptName());
            ex.setRoleNamesStr(u.getRoleNames() == null ? "" : String.join(", ", u.getRoleNames()));
            ex.setPhoneNumber(u.getPhoneNumber());
            ex.setEmailAddress(u.getEmailAddress());
            ex.setStatusLabel(u.getStatusFlag() != null && u.getStatusFlag() == 1 ? "正常启用" : "已停用");
            ex.setLastLoginIp(u.getLastLoginIp());
            ex.setCreateTimeStr(DateTimeUtils.format(u.getCreateTime()));
            return ex;
        }).toList();
    }

    /**
     * 新增或更新系统用户并同步角色绑定关系。
     * <p>
     * 流程按“参数归一化 -> 目标权限前置校验 -> 部门与角色边界校验 -> 核心写入 -> 提交后会话失效”组织，
     * 保证任何越权请求在触碰部门/角色表前即被拦截。
     * </p>
     *
     * @return 保存后的用户主键 ID
     */
    @Transactional(rollbackFor = Exception.class)
    public Long saveUser(UserSaveDTO dto) {
        // 一、参数归一化与操作者加载
        String account = dto.getUserAccount().trim().toLowerCase(Locale.ROOT);
        LoginUser operator = requireOperator();
        SysUser currentTarget = null;
        if (dto.getId() != null) {
            currentTarget = userMapper.selectById(dto.getId());
            if (currentTarget == null) {
                throw new BizException("目标用户不存在");
            }
        }

        // 二、前置条件：优先拦截目标用户越权与内置账号保护，避免先暴露部门或角色存在性
        Long superAdminRoleId = findSuperAdminRoleId();
        Set<Long> oldRoleIds = Collections.emptySet();
        if (currentTarget != null) {
            oldRoleIds = loadUserRoleIds(currentTarget.getId());
            assertCanManageTargetUser(currentTarget, oldRoleIds, superAdminRoleId, operator);
            assertUserUpdatePreconditions(dto, account, currentTarget, operator);
        }

        boolean deptChangedOrCreate = (currentTarget == null) || !Objects.equals(currentTarget.getDeptId(), dto.getDeptId());
        validateTargetDept(dto.getDeptId(), deptChangedOrCreate);
        assertDeptInDataScope(dto.getDeptId(), currentTarget == null, dto.getId(), operator);

        List<Long> cleanedRoleIds = resolveTargetRolesForSave(
                dto.getRoleIds(), currentTarget, oldRoleIds, superAdminRoleId, operator);

        // 三、核心写入（新增 / 更新分离 + 角色绑定同步）
        SaveUserOutcome outcome;
        if (currentTarget == null) {
            SysUser existing = findUserByAccount(account);
            outcome = createUser(dto, account, existing);
        } else {
            outcome = updateUser(dto, currentTarget);
        }

        String kickReason = outcome.kickReason();
        if (cleanedRoleIds != null) {
            boolean roleChanged = syncUserRoles(outcome.userId(), account, currentTarget != null, oldRoleIds, cleanedRoleIds);
            if (roleChanged && kickReason == null) {
                kickReason = "您的角色权限已变更，请重新登录加载最新权限";
            }
        }

        // 四、后置动作：停用账号、变更部门或角色后，在事务提交后踢出全部在线会话
        if (kickReason != null) {
            kickUserSessionsAfterCommit(outcome.userId(), kickReason);
        }
        return outcome.userId();
    }

    /**
     * 逻辑删除用户并清理其角色绑定，在事务提交后踢出全部在线会话（目标不存在时幂等返回）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteUser(Long userId) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            return;
        }
        if (isBuiltinProtectedAccount(user.getUserAccount())) {
            throw new BizException("系统内置账号 [" + user.getUserAccount() + "] 受保护，不可删除");
        }
        LoginUser operator = requireOperator();
        if (userId.equals(operator.getUserId())) {
            throw new BizException("不允许删除当前正在登录的自身账号");
        }
        assertCanManageTargetUser(user, loadUserRoleIds(user.getId()), findSuperAdminRoleId(), operator);

        AuditContext.setSummary("删除用户「" + user.getUserName() + "」（账号=" + user.getUserAccount() + ", ID=" + userId + "）");
        userMapper.deleteById(userId);
        userRoleMapper.delete(new LambdaQueryWrapper<SysUserRole>().eq(SysUserRole::getUserId, userId));
        kickUserSessionsAfterCommit(userId, "您的账号已被管理员移除");
    }

    /**
     * 管理员将目标用户密码重置为系统默认初始密码（设置首次登录强制改密标记、清理锁定与错误计数，并在提交后踢出旧会话）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void resetUserPassword(UserResetPwdDTO dto) {
        // 一、前置条件：加载目标并校验分级权限，严禁重置创世超管或自身密码
        SysUser user = userMapper.selectById(dto.getUserId());
        if (user == null) {
            throw new BizException("用户不存在");
        }
        LoginUser operator = requireOperator();
        if (BUILTIN_ADMIN_ACCOUNT.equalsIgnoreCase(user.getUserAccount())) {
            throw new BizException("系统内置超级管理员账号不允许在用户管理中重置密码，请通过个人中心修改");
        }
        if (user.getId().equals(operator.getUserId())) {
            throw new BizException("不允许在用户管理中重置自身密码，请通过个人中心修改");
        }
        assertCanManageTargetUser(user, loadUserRoleIds(user.getId()), findSuperAdminRoleId(), operator);

        String defaultPlainPwd = configService.getValue(SysConfigService.KEY_PWD_DEFAULT_INIT, "Trust@14723");
        validatePasswordComplexity(defaultPlainPwd, user.getUserAccount());

        // 二、核心写入
        String newSalt = DigestUtils.generateSaltHex();
        String newHash = DigestUtils.hashPasswordSm3(defaultPlainPwd, newSalt);
        LocalDateTime now = LocalDateTime.now();

        userMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, user.getId())
                .set(SysUser::getPasswordSalt, newSalt)
                .set(SysUser::getPasswordHash, newHash)
                .set(SysUser::getPwdErrorCount, 0)
                .set(SysUser::getLockExpireTime, null)
                .set(SysUser::getPwdUpdateTime, now)
                .set(SysUser::getPwdResetFlag, 1)
                .set(SysUser::getUpdateTime, now));

        // 三、后置动作
        clearPwdErrorCounterQuietly(user.getId());
        kickUserSessionsAfterCommit(user.getId(), "管理员已将您的登录密码重置为系统默认初始密码，请重新登录并修改密码");
    }

    /**
     * 管理员手动解除密码连续输错导致的账号锁定，并清理 Redis 错误计数键。
     */
    @Transactional(rollbackFor = Exception.class)
    public void unlockUserAccount(Long userId) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException("用户不存在");
        }
        LoginUser operator = requireOperator();
        assertCanManageTargetUser(user, loadUserRoleIds(user.getId()), findSuperAdminRoleId(), operator);

        userMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, userId)
                .set(SysUser::getPwdErrorCount, 0)
                .set(SysUser::getLockExpireTime, null)
                .set(SysUser::getUpdateTime, LocalDateTime.now()));
        clearPwdErrorCounterQuietly(userId);
    }

    /**
     * 管理员强制踢出指定用户的全部在线会话并推送 SSE 下线提醒。
     *
     * @return 实际踢出的在线会话数
     */
    public int forceKickUser(Long userId) {
        LoginUser operator = requireOperator();
        if (userId.equals(operator.getUserId())) {
            throw new BizException("不能在用户列表中强制踢出自己，请使用右上角退出登录");
        }
        SysUser target = userMapper.selectById(userId);
        if (target == null) {
            throw new BizException("目标用户不存在");
        }
        if (BUILTIN_ADMIN_ACCOUNT.equalsIgnoreCase(target.getUserAccount())) {
            throw new BizException("系统内置超级管理员账号不允许强制下线");
        }
        assertCanManageTargetUser(target, loadUserRoleIds(target.getId()), findSuperAdminRoleId(), operator);
        return tokenSessionManager.kickUserSessions(userId, "您已被系统管理员强制下线");
    }

    /**
     * 更新当前登录用户的个人基本资料（姓名、手机号、邮箱、头像）。
     * <p>
     * 副作用：事务提交后同步刷新当前 Redis 会话中的 {@code LoginUser.userName}，
     * 使后续操作审计日志立即记录最新显示名称。
     * </p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateMyProfile(Long userId, ProfileUpdateDTO dto) {
        SysUser user = userMapper.selectById(userId);
        if (user == null) {
            throw new BizException("用户信息不存在");
        }
        String updatedName = dto.getUserName().trim();
        user.setUserName(updatedName);
        user.setPhoneNumber(StringUtils.trimToNull(dto.getPhoneNumber()));
        user.setEmailAddress(normalizeEmail(dto.getEmailAddress()));
        user.setAvatarUrl(StringUtils.trimToNull(dto.getAvatarUrl()));
        userMapper.updateById(user);

        LoginUser currentSession = SecurityContextUtils.getLoginUser();
        if (currentSession != null && Objects.equals(currentSession.getUserId(), userId)) {
            TransactionUtils.afterCommit(() -> {
                currentSession.setUserName(updatedName);
                tokenSessionManager.updateSessionUser(currentSession);
            });
        }
    }

    private record SaveUserOutcome(Long userId, String kickReason) {
    }

    /**
     * 解析并校验本次保存操作允许写入的角色集合（返回 {@code null} 表示不修改原有角色关联）。
     * <p>
     * 不变量：
     * 1. 无 {@code sys:user:assign-role} 权限时，新增必须空角色，编辑禁止变更原角色；
     * 2. 编辑当前登录人自身账号时（含 L1 自定义超管与 L2 普通管理员），一律禁止变更自身角色，
     *    若前端回传原角色集合未改动则静默跳过角色同步，防止误触发“分配 super_admin”拦截或自我提权/降权。
     * </p>
     */
    private List<Long> resolveTargetRolesForSave(
            List<Long> rawRoleIds,
            SysUser currentTarget,
            Set<Long> oldRoleIds,
            Long superAdminRoleId,
            LoginUser operator) {
        boolean isEdit = currentTarget != null;
        boolean isSelf = isEdit && Objects.equals(currentTarget.getId(), operator.getUserId());

        if (isSelf) {
            if (rawRoleIds != null) {
                Set<Long> reqRoleIds = rawRoleIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
                if (!oldRoleIds.equals(reqRoleIds)) {
                    throw new BizException("权限不足：不允许修改当前登录账号自身的角色列表");
                }
            }
            return null;
        }

        if (!hasAssignRolePerm(operator)) {
            if (!isEdit) {
                if (rawRoleIds != null && !rawRoleIds.isEmpty()) {
                    throw new BizException("权限不足：缺少分配用户角色权限 [" + PERM_ASSIGN_ROLE + "]，新建用户时不允许分配角色");
                }
                return Collections.emptyList();
            }
            if (rawRoleIds != null) {
                Set<Long> reqRoleIds = rawRoleIds.stream().filter(Objects::nonNull).collect(Collectors.toSet());
                if (!oldRoleIds.equals(reqRoleIds)) {
                    throw new BizException("权限不足：缺少分配用户角色权限 [" + PERM_ASSIGN_ROLE + "]，不允许变更用户角色");
                }
            }
            return null;
        }

        return normalizeAndValidateRoles(rawRoleIds, oldRoleIds, superAdminRoleId, operator);
    }

    private List<Long> normalizeAndValidateRoles(
            List<Long> rawRoleIds, Set<Long> oldRoleIds, Long superAdminRoleId, LoginUser operator) {
        if (rawRoleIds == null) {
            return null;
        }
        List<Long> cleaned = rawRoleIds.stream().filter(Objects::nonNull).distinct().toList();
        // 超级管理员角色包含全站全部权限，同时勾选超管与其他普通角色时归一化为仅保留超管
        if (superAdminRoleId != null && cleaned.contains(superAdminRoleId)) {
            cleaned = List.of(superAdminRoleId);
        }
        validateRolesAssignable(cleaned, oldRoleIds, superAdminRoleId, operator);
        return cleaned;
    }

    private void assertUserUpdatePreconditions(UserSaveDTO dto, String account, SysUser current, LoginUser operator) {
        if (BUILTIN_ADMIN_ACCOUNT.equalsIgnoreCase(current.getUserAccount())) {
            throw new BizException("系统内置超级管理员账号受保护，请通过个人中心维护个人资料与密码");
        }
        if (!current.getUserAccount().equalsIgnoreCase(account)) {
            throw new BizException("登录账号创建后不允许修改");
        }
        if (isBuiltinProtectedAccount(current.getUserAccount())
                && dto.getStatusFlag() != null && !Integer.valueOf(1).equals(dto.getStatusFlag())) {
            throw new BizException("系统内置账号 [" + current.getUserAccount() + "] 不允许停用");
        }
        if (current.getId().equals(operator.getUserId())
                && dto.getStatusFlag() != null && !Integer.valueOf(1).equals(dto.getStatusFlag())) {
            throw new BizException("不允许停用当前正在登录的自身账号");
        }
    }

    private SaveUserOutcome createUser(UserSaveDTO dto, String account, SysUser existing) {
        if (existing != null) {
            throw new BizException("登录账号 [" + account + "] 已存在，请勿重复添加");
        }
        String plainPwd;
        if (Boolean.TRUE.equals(dto.getUseDefaultPassword())) {
            plainPwd = configService.getValue(SysConfigService.KEY_PWD_DEFAULT_INIT, "Trust@14723");
        } else {
            if (dto.getPasswordCipher() == null || dto.getPasswordCipher().isBlank()) {
                throw new BizException("新增用户时必须设置初始密码");
            }
            plainPwd = serverCryptoService.decryptPasswordPayload(dto.getPasswordCipher());
        }
        validatePasswordComplexity(plainPwd, account);

        String salt = DigestUtils.generateSaltHex();
        String hash = DigestUtils.hashPasswordSm3(plainPwd, salt);

        SysUser user = new SysUser();
        user.setDeptId(dto.getDeptId());
        user.setUserAccount(account);
        user.setUserName(dto.getUserName().trim());
        user.setPasswordSalt(salt);
        user.setPasswordHash(hash);
        user.setPhoneNumber(StringUtils.trimToNull(dto.getPhoneNumber()));
        user.setEmailAddress(normalizeEmail(dto.getEmailAddress()));
        user.setStatusFlag(dto.getStatusFlag() == null ? 1 : dto.getStatusFlag());
        user.setPwdErrorCount(0);
        user.setPwdUpdateTime(LocalDateTime.now());
        // 管理员新建的账号要求首次登录修改初始密码
        user.setPwdResetFlag(1);
        user.setRemarkText(StringUtils.trimToNull(dto.getRemarkText()));
        user.setDeletedId(0L);
        userMapper.insert(user);
        return new SaveUserOutcome(user.getId(), null);
    }

    private SaveUserOutcome updateUser(UserSaveDTO dto, SysUser current) {
        boolean deptChanged = !Objects.equals(current.getDeptId(), dto.getDeptId());
        current.setDeptId(dto.getDeptId());
        current.setUserName(dto.getUserName().trim());
        current.setPhoneNumber(StringUtils.trimToNull(dto.getPhoneNumber()));
        current.setEmailAddress(normalizeEmail(dto.getEmailAddress()));
        current.setStatusFlag(dto.getStatusFlag() == null ? current.getStatusFlag() : dto.getStatusFlag());
        current.setRemarkText(StringUtils.trimToNull(dto.getRemarkText()));
        userMapper.updateById(current);

        String kickReason = null;
        if (Integer.valueOf(0).equals(current.getStatusFlag())) {
            kickReason = "您的账号已被管理员停用，会话已终止";
        } else if (deptChanged) {
            kickReason = "您的所属部门已调整，请重新登录加载最新数据权限";
        }
        return new SaveUserOutcome(current.getId(), kickReason);
    }

    private boolean syncUserRoles(
            Long targetUserId,
            String targetAccount,
            boolean isEdit,
            Set<Long> oldRoleIds,
            List<Long> cleanedRoleIds) {
        boolean roleChanged = isEdit && !oldRoleIds.equals(new HashSet<>(cleanedRoleIds));
        if (isEdit && isBuiltinProtectedAccount(targetAccount)) {
            String requiredRoleCode = BUILTIN_ACCOUNT_REQUIRED_ROLE.get(targetAccount.toLowerCase(Locale.ROOT));
            if (requiredRoleCode != null) {
                List<SysRole> assignedRoles = cleanedRoleIds.isEmpty()
                        ? Collections.emptyList()
                        : roleMapper.selectList(new LambdaQueryWrapper<SysRole>().in(SysRole::getId, cleanedRoleIds));
                boolean hasRequired = assignedRoles.stream()
                        .anyMatch(r -> requiredRoleCode.equalsIgnoreCase(r.getRoleCode()));
                if (!hasRequired) {
                    throw new BizException("系统内置账号 [" + targetAccount + "] 的专属内置角色 [" + requiredRoleCode + "] 不可剥离或替换");
                }
            }
        }

        userRoleMapper.delete(new LambdaQueryWrapper<SysUserRole>().eq(SysUserRole::getUserId, targetUserId));
        LocalDateTime now = LocalDateTime.now();
        for (Long roleId : cleanedRoleIds) {
            userRoleMapper.insert(new SysUserRole(targetUserId, roleId, now));
        }
        return roleChanged;
    }

    private static boolean hasAssignRolePerm(LoginUser operator) {
        if (operator == null) {
            return false;
        }
        if (operator.isSuperAdmin()) {
            return true;
        }
        Set<String> perms = operator.getPermCodes();
        return perms != null && (perms.contains(LoginUser.ALL_PERMISSION_WILDCARD) || perms.contains(PERM_ASSIGN_ROLE));
    }

    /**
     * 校验操作者对目标用户具备分级管理权与行级数据权限（L0 / L1 / L2 完整隔离，杜绝纵向与横向越权）。
     * <p>
     * 规则矩阵：
     * - 目标为 L0 创世超管（admin）：仅 L0 可通过前置（实际写操作由各业务方法进一步拒绝，仅个人中心可维护）；
     * - 目标为 L1 自定义超管：L0 可管理；L1 仅可管理自身（不可删/停/踢/改密/改角色），严禁操作其他自定义超管；L2 一律拒绝；
     * - 目标为 L2 普通管理员/用户：L0/L1 可管理；L2 不可操作其他内置账号，且目标持有的全部角色必须落在操作者自身权限上限内
     *   （无论操作者是否拥有 {@code sys:user:assign-role}，防止低权管理员通过重置密码接管高权自定义管理员账号）。
     * </p>
     */
    private void assertCanManageTargetUser(
            SysUser target, Set<Long> targetRoleIds, Long superAdminRoleId, LoginUser operator) {
        boolean isSelf = Objects.equals(target.getId(), operator.getUserId());
        boolean targetIsGenesisAdmin = BUILTIN_ADMIN_ACCOUNT.equalsIgnoreCase(target.getUserAccount());
        boolean targetIsSuperAdmin = targetIsGenesisAdmin
                || (superAdminRoleId != null && targetRoleIds.contains(superAdminRoleId));

        if (targetIsGenesisAdmin) {
            if (!operator.isBuiltinSuperAdmin()) {
                log.warn("拦截越权操作创世超管账号: operator={}, target={}", operator.getUserAccount(), target.getUserAccount());
                throw new BizException("权限不足：仅系统内置超级管理员允许操作超级管理员账号");
            }
            return;
        }

        if (targetIsSuperAdmin) {
            if (operator.isBuiltinSuperAdmin()) {
                return;
            }
            if (operator.isCustomSuperAdmin() && isSelf) {
                return;
            }
            log.warn("拦截越权操作其他自定义超管账号: operator={}, target={}", operator.getUserAccount(), target.getUserAccount());
            throw new BizException("权限不足：仅系统内置超级管理员允许操作其他超级管理员账号");
        }

        if (!operator.isSuperAdmin()) {
            if (isBuiltinProtectedAccount(target.getUserAccount()) && !isSelf) {
                throw new BizException("权限不足：系统内置账号 [" + target.getUserAccount() + "] 仅超级管理员可维护");
            }
            if (!isSelf && !targetRoleIds.isEmpty()) {
                List<SysRole> targetRoles = roleMapper.selectList(
                        new LambdaQueryWrapper<SysRole>().in(SysRole::getId, targetRoleIds));
                for (SysRole role : targetRoles) {
                    rolePermService.assertRoleAssignableToUser(role, operator);
                }
            }
        }
        assertUserInDataScope(target, operator);
    }

    private void assertUserInDataScope(SysUser target, LoginUser operator) {
        if (operator.isSuperAdmin() || operator.isDataScopeAll()) {
            return;
        }
        Set<Long> allowedDepts = operator.getDataScopeDeptIds();
        boolean inDeptScope = target.getDeptId() != null
                && allowedDepts != null && allowedDepts.contains(target.getDeptId());
        boolean inSelfScope = operator.isDataScopeSelfOnly()
                && Objects.equals(target.getId(), operator.getUserId());
        if (!inDeptScope && !inSelfScope) {
            throw new BizException("权限不足：无权操作数据权限范围之外的用户");
        }
    }

    private void assertDeptInDataScope(Long targetDeptId, boolean isCreate, Long targetUserId, LoginUser operator) {
        if (operator.isSuperAdmin() || operator.isDataScopeAll()) {
            return;
        }
        Set<Long> allowedDepts = operator.getDataScopeDeptIds();
        boolean hasDeptScope = allowedDepts != null && !allowedDepts.isEmpty();
        if (hasDeptScope) {
            if (targetDeptId != null && allowedDepts.contains(targetDeptId)) {
                return;
            }
            if (!isCreate && operator.isDataScopeSelfOnly()
                    && Objects.equals(targetUserId, operator.getUserId())
                    && Objects.equals(targetDeptId, operator.getDeptId())) {
                return;
            }
            throw new BizException("权限不足：无权操作数据权限范围之外的部门");
        }
        if (isCreate || !operator.isDataScopeSelfOnly()
                || !Objects.equals(targetUserId, operator.getUserId())
                || !Objects.equals(targetDeptId, operator.getDeptId())) {
            throw new BizException("权限不足：仅本人数据权限下不允许新增用户或分配其他部门");
        }
    }

    private void validateTargetDept(Long deptId, boolean requireEnabled) {
        if (deptId == null) {
            throw new BizException("请选择所属部门");
        }
        SysDept dept = deptService.findDeptById(deptId);
        if (dept == null) {
            throw new BizException("所选所属部门不存在");
        }
        if (requireEnabled && Integer.valueOf(0).equals(dept.getStatusFlag())) {
            throw new BizException("所选所属部门 [" + dept.getDeptName() + "] 已停用，请选择启用状态的部门");
        }
    }

    private void validateRolesAssignable(
            List<Long> roleIds, Set<Long> oldRoleIds, Long superAdminRoleId, LoginUser operator) {
        if (roleIds.isEmpty()) {
            return;
        }
        if (!operator.isBuiltinSuperAdmin()
                && superAdminRoleId != null && roleIds.contains(superAdminRoleId)) {
            throw new BizException("权限不足：仅系统内置超级管理员允许分配超级管理员角色");
        }
        List<SysRole> targetRoles = roleMapper.selectList(new LambdaQueryWrapper<SysRole>().in(SysRole::getId, roleIds));
        if (targetRoles.size() != roleIds.size()) {
            throw new BizException("所选角色中存在无效或已删除的角色");
        }
        for (SysRole role : targetRoles) {
            boolean isNewlyAdded = oldRoleIds == null || !oldRoleIds.contains(role.getId());
            if (isNewlyAdded && Integer.valueOf(0).equals(role.getStatusFlag())) {
                throw new BizException("所选角色 [" + role.getRoleName() + "] 已停用，无法分配");
            }
            if (!operator.isSuperAdmin()) {
                rolePermService.assertRoleAssignableToUser(role, operator);
            }
        }
    }

    private LoginUser requireOperator() {
        LoginUser operator = SecurityContextUtils.getLoginUser();
        if (operator == null) {
            throw new BizException("当前未登录");
        }
        return operator;
    }

    /** 按唯一索引列 user_account（结合逻辑删除）查询用户 */
    private SysUser findUserByAccount(String normalizedAccount) {
        return userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUserAccount, normalizedAccount));
    }

    /** 按唯一索引列 role_code 查询超级管理员角色主键 */
    private Long findSuperAdminRoleId() {
        SysRole superAdminRole = roleMapper.selectOne(new LambdaQueryWrapper<SysRole>()
                .eq(SysRole::getRoleCode, LoginUser.SUPER_ADMIN_ROLE)
                .select(SysRole::getId));
        return superAdminRole != null ? superAdminRole.getId() : null;
    }

    private Set<Long> loadUserRoleIds(Long userId) {
        return userRoleMapper.selectList(new LambdaQueryWrapper<SysUserRole>().eq(SysUserRole::getUserId, userId))
                .stream().map(SysUserRole::getRoleId).collect(Collectors.toSet());
    }

    private void kickUserSessionsAfterCommit(Long userId, String reason) {
        TransactionUtils.afterCommit(() -> tokenSessionManager.kickUserSessions(userId, reason));
    }

    private void clearPwdErrorCounterQuietly(Long userId) {
        if (redisUtils != null) {
            try {
                redisUtils.delete(AuthService.PWD_ERR_COUNTER_PREFIX + userId);
            } catch (Exception ex) {
                log.warn("清理用户密码错误计数缓存失败（不影响主事务）: userId={}", userId, ex);
            }
        }
    }

    private LambdaQueryWrapper<SysUser> buildUserQueryWrapper(UserQueryDTO query) {
        LambdaQueryWrapper<SysUser> wrapper = new LambdaQueryWrapper<>();
        if (query.getKeyword() != null && !query.getKeyword().isBlank()) {
            String kw = query.getKeyword().trim();
            String kwLower = kw.toLowerCase(Locale.ROOT);
            wrapper.and(w -> w.like(SysUser::getUserAccount, kwLower)
                    .or().like(SysUser::getUserName, kw)
                    .or().like(SysUser::getPhoneNumber, kw));
        }
        if (query.getStatusFlag() != null) {
            wrapper.eq(SysUser::getStatusFlag, query.getStatusFlag());
        }
        if (query.getDeptId() != null) {
            Set<Long> deptAndChildren = deptService.listDeptAndDescendantIds(query.getDeptId());
            wrapper.in(SysUser::getDeptId, deptAndChildren);
        }
        // 非 L0 创世超管查询/导出用户时隐藏创世 admin 及其他自定义超管（L1 自定义超管保留自身可见）
        LoginUser operator = SecurityContextUtils.getLoginUser();
        if (operator != null && !operator.isBuiltinSuperAdmin()) {
            wrapper.ne(SysUser::getUserAccount, BUILTIN_ADMIN_ACCOUNT);
            Long superAdminRoleId = findSuperAdminRoleId();
            if (superAdminRoleId != null) {
                Set<Long> superAdminUserIds = userRoleMapper.selectList(new LambdaQueryWrapper<SysUserRole>()
                                .eq(SysUserRole::getRoleId, superAdminRoleId)
                                .select(SysUserRole::getUserId))
                        .stream()
                        .map(SysUserRole::getUserId)
                        .collect(Collectors.toSet());
                if (operator.isCustomSuperAdmin() && operator.getUserId() != null) {
                    superAdminUserIds.remove(operator.getUserId());
                }
                if (!superAdminUserIds.isEmpty()) {
                    wrapper.notIn(SysUser::getId, superAdminUserIds);
                }
            }
        }
        DataScopeHelper.apply(wrapper, SysUser::getDeptId, SysUser::getId);
        wrapper.orderByAsc(SysUser::getId);
        return wrapper;
    }

    private List<UserVO> convertToUserVOs(List<SysUser> users) {
        if (users == null || users.isEmpty()) {
            return Collections.emptyList();
        }
        Set<Long> userIds = users.stream().map(SysUser::getId).collect(Collectors.toSet());
        List<SysUserRole> userRoles = userRoleMapper.selectList(
                new LambdaQueryWrapper<SysUserRole>().in(SysUserRole::getUserId, userIds));

        Map<Long, SysRole> roleMap = new HashMap<>();
        if (!userRoles.isEmpty()) {
            Set<Long> roleIds = userRoles.stream().map(SysUserRole::getRoleId).collect(Collectors.toSet());
            List<SysRole> roles = roleMapper.selectList(new LambdaQueryWrapper<SysRole>()
                    .in(SysRole::getId, roleIds));
            roles.forEach(r -> roleMap.put(r.getId(), r));
        }

        Set<Long> deptIds = users.stream().map(SysUser::getDeptId).filter(Objects::nonNull).collect(Collectors.toSet());
        Map<Long, String> deptNameMap = deptService.mapDeptNamesByIds(deptIds);

        Map<Long, List<Long>> userRoleIdsMap = userRoles.stream()
                .collect(Collectors.groupingBy(SysUserRole::getUserId,
                        Collectors.mapping(SysUserRole::getRoleId, Collectors.toList())));

        Set<Long> onlineUserIds = tokenSessionManager.getOnlineUserIds();
        LocalDateTime now = LocalDateTime.now();

        return users.stream().map(u -> {
            UserVO vo = new UserVO();
            vo.setId(u.getId());
            vo.setDeptId(u.getDeptId());
            vo.setDeptName(u.getDeptId() != null ? deptNameMap.get(u.getDeptId()) : null);
            vo.setUserAccount(u.getUserAccount());
            vo.setUserName(u.getUserName());
            vo.setPhoneNumber(u.getPhoneNumber());
            vo.setEmailAddress(u.getEmailAddress());
            vo.setStatusFlag(u.getStatusFlag());
            vo.setPwdErrorCount(u.getPwdErrorCount());
            vo.setLockExpireTime(u.getLockExpireTime());
            vo.setLocked(u.getLockExpireTime() != null && u.getLockExpireTime().isAfter(now));
            vo.setOnline(onlineUserIds.contains(u.getId()));
            vo.setLastLoginIp(u.getLastLoginIp());
            vo.setLastLoginTime(u.getLastLoginTime());
            vo.setCreateTime(u.getCreateTime());
            vo.setRemarkText(u.getRemarkText());

            List<Long> rIds = userRoleIdsMap.getOrDefault(u.getId(), Collections.emptyList());
            vo.setRoleIds(rIds);
            vo.setRoleNames(rIds.stream()
                    .map(roleMap::get)
                    .filter(Objects::nonNull)
                    .map(SysRole::getRoleName)
                    .toList());
            return vo;
        }).toList();
    }

    private String normalizeEmail(String value) {
        String trimmed = StringUtils.trimToNull(value);
        return trimmed == null ? null : trimmed.toLowerCase(Locale.ROOT);
    }
}
