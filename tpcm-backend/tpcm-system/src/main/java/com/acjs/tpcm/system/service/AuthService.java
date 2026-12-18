package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.acjs.tpcm.common.crypto.DigestUtils;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.orm.TransactionUtils;
import com.acjs.tpcm.framework.security.manager.SecurityContextUtils;
import com.acjs.tpcm.framework.security.manager.ServerCryptoService;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.system.domain.dto.ChangePasswordDTO;
import com.acjs.tpcm.system.domain.dto.LoginRequestDTO;
import com.acjs.tpcm.system.domain.entity.SysUser;
import com.acjs.tpcm.system.domain.vo.CaptchaVO;
import com.acjs.tpcm.system.domain.vo.CurrentUserInfoVO;
import com.acjs.tpcm.system.domain.vo.LoginResultVO;
import com.acjs.tpcm.system.mapper.SysUserMapper;
import com.acjs.tpcm.system.support.ArithmeticCaptchaGenerator;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

/**
 * 认证登录、口令安全校验与单 Token 会话签发服务
 * <p>
 * 与 Spring Security 的职责边界：
 * 1. 本类负责登录认证入口（验证码一次性核销、防爆破锁定、SM2 密文解密、PBKDF2-HMAC-SM3 验密、口令周期校验与单 Token 签发）；
 * 2. 后续每次业务请求的鉴权交由 {@code SecurityConfig} + {@code TokenAuthenticationFilter} 解析 Bearer Token、
 *    还原 {@link LoginUser} 至 {@code SecurityContextHolder}，并由方法级 {@code @PreAuthorize} 执行权限拦截。
 * </p>
 */
@Service
public class AuthService {

    public static final String PWD_ERR_COUNTER_PREFIX = "tpcm:auth:pwd-err:";
    private static final String CAPTCHA_CACHE_PREFIX = "tpcm:auth:captcha:";

    private final ArithmeticCaptchaGenerator captchaGenerator;
    private final RedisUtils redisUtils;
    private final ServerCryptoService serverCryptoService;
    private final SysUserMapper userMapper;
    private final SysRolePermService rolePermService;
    private final SysMenuService menuService;
    private final SysDeptService deptService;
    private final SysConfigService configService;
    private final TokenSessionManager tokenSessionManager;
    private final SysAuditService auditService;

    public AuthService(
            ArithmeticCaptchaGenerator captchaGenerator,
            RedisUtils redisUtils,
            ServerCryptoService serverCryptoService,
            SysUserMapper userMapper,
            SysRolePermService rolePermService,
            SysMenuService menuService,
            SysDeptService deptService,
            SysConfigService configService,
            TokenSessionManager tokenSessionManager,
            SysAuditService auditService) {
        this.captchaGenerator = captchaGenerator;
        this.redisUtils = redisUtils;
        this.serverCryptoService = serverCryptoService;
        this.userMapper = userMapper;
        this.rolePermService = rolePermService;
        this.menuService = menuService;
        this.deptService = deptService;
        this.configService = configService;
        this.tokenSessionManager = tokenSessionManager;
        this.auditService = auditService;
    }

    /**
     * 生成算术验证码并附带返回服务端 SM2 公钥与平台名称（验证码 2 分钟有效，一次性核销）。
     */
    public CaptchaVO generateCaptcha() {
        var generated = captchaGenerator.generate();
        String key = UUID.randomUUID().toString().replace("-", "");
        redisUtils.set(CAPTCHA_CACHE_PREFIX + key, generated.expectedAnswer(), Duration.ofMinutes(2));
        String siteName = configService.getValue(SysConfigService.KEY_SITE_NAME, "可信管理平台");
        return new CaptchaVO(key, generated.imageBase64(), serverCryptoService.getSm2PublicKeyHex(), siteName);
    }

    /**
     * 执行本地账密登录校验并签发受控单 Token 会话。
     * <p>
     * 校验顺序：一次性验证码 -> 账号存在与启用态 -> 防爆破锁定期 -> SM2 解密与 SM3 验密（按需静默升级旧哈希）-> 签发会话。
     * 账号不存在或密码错误统一返回模糊提示，避免对外暴露账号枚举信息。
     * </p>
     */
    public LoginResultVO login(LoginRequestDTO dto, String clientIp, String userAgent) {
        // 统一归一化为小写，保证 PostgreSQL 与 MariaDB 账号查询大小写口径一致
        String account = dto.getUserAccount().trim().toLowerCase(Locale.ROOT);

        verifyCaptchaOnce(dto.getCaptchaKey(), dto.getCaptchaCode(), account, clientIp, userAgent);

        SysUser user = findUserByAccount(account);
        if (user == null) {
            auditService.recordLoginAuditAsync(account, "PWD_ERR", clientIp, userAgent, 0, "登录账号不存在");
            throw new BizException("账号或密码不正确");
        }
        if (user.getStatusFlag() != null && user.getStatusFlag() == 0) {
            auditService.recordLoginAuditAsync(account, "DISABLED_BLOCK", clientIp, userAgent, 0, "尝试登录已停用账号");
            throw new BizException("该账号已被停用，请联系系统管理员");
        }

        LocalDateTime now = LocalDateTime.now();
        if (user.getLockExpireTime() != null && user.getLockExpireTime().isAfter(now)) {
            long remainMin = Math.max(1L, ChronoUnit.MINUTES.between(now, user.getLockExpireTime()) + 1L);
            auditService.recordLoginAuditAsync(account, "LOCKED_REJECT", clientIp, userAgent, 0,
                    "锁定期内拒绝登录，剩余约 " + remainMin + " 分钟");
            throw new BizException("密码连续输错次数过多，账号已安全锁定，请约 " + remainMin + " 分钟后再试或联系管理员解锁");
        }

        String plainPassword = serverCryptoService.decryptPasswordPayload(dto.getPasswordCipher());
        if (!DigestUtils.verifyPasswordSm3(plainPassword, user.getPasswordSalt(), user.getPasswordHash())) {
            handlePasswordMismatch(user, clientIp, userAgent, now);
        }

        rehashPasswordIfNeeded(user, plainPassword);
        return issueTokenForVerifiedUser(user, clientIp, userAgent, false);
    }

    /**
     * 统一会话签发出口（本地账密登录与外部 SSO 单点认证共用）。
     * <p>
     * 副作用：清零密码错误计数与锁定时间、写入最近登录 IP/时间、创建 Redis 会话并在开启单点登录时踢出旧端、异步记审计日志。
     * </p>
     *
     * @param skipPasswordCycleCheck 为 {@code true} 时跳过本地口令有效周期与首次改密检查（用于可信上游 SSO 登录）
     */
    public LoginResultVO issueTokenForVerifiedUser(
            SysUser user, String clientIp, String userAgent, boolean skipPasswordCycleCheck) {
        LocalDateTime now = LocalDateTime.now();

        userMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, user.getId())
                .set(SysUser::getPwdErrorCount, 0)
                .set(SysUser::getLockExpireTime, null)
                .set(SysUser::getLastLoginIp, clientIp)
                .set(SysUser::getLastLoginTime, now));
        clearPwdErrorCounterQuietly(user.getId());

        PasswordCycleCheckResult pwdCheck = skipPasswordCycleCheck
                ? new PasswordCycleCheckResult(false, null)
                : evaluatePasswordCycle(user, now);

        var bundle = rolePermService.loadRoleAndPermCodesByUserId(user.getId(), user.getDeptId());
        int idleExpireMin = configService.getIntValue(
                SysConfigService.KEY_TOKEN_EXPIRE_MIN, SysConfigService.DEFAULT_TOKEN_EXPIRE_MINUTES);
        int absExpireMin = configService.getIntValue(
                SysConfigService.KEY_TOKEN_ABSOLUTE_EXPIRE_MIN, SysConfigService.DEFAULT_TOKEN_ABSOLUTE_EXPIRE_MINUTES);
        boolean idleRenewal = configService.getBooleanValue(SysConfigService.KEY_TOKEN_IDLE_RENEWAL, true);

        LoginUser loginUser = new LoginUser();
        loginUser.setUserId(user.getId());
        loginUser.setDeptId(user.getDeptId());
        loginUser.setUserAccount(user.getUserAccount());
        loginUser.setUserName(user.getUserName());
        loginUser.setLoginIp(clientIp);
        loginUser.setLoginTime(now);
        loginUser.setPasswordChangeRequired(pwdCheck.forceChange());
        loginUser.setExpireMinutes(idleExpireMin);
        loginUser.setAbsoluteExpireMinutes(absExpireMin);
        loginUser.setIdleRenewalEnabled(idleRenewal);
        loginUser.setRoleCodes(bundle.roleCodes());
        loginUser.setPermCodes(bundle.permCodes());
        loginUser.setDataScopeAll(bundle.dataScopeAll());
        loginUser.setDataScopeSelfOnly(bundle.dataScopeSelfOnly());
        loginUser.setDataScopeDeptIds(bundle.dataScopeDeptIds());

        String accessToken = tokenSessionManager.createSession(loginUser);
        if (configService.getBooleanValue(SysConfigService.KEY_TOKEN_SINGLE_LOGIN, false)) {
            String kickReason = "您的账号已在其他终端（IP: " + clientIp + "）登录，当前会话已自动安全退出";
            tokenSessionManager.kickOtherSessions(user.getId(), loginUser.getTokenId(), kickReason);
        }
        auditService.recordLoginAuditAsync(user.getUserAccount(), "LOGIN_OK", clientIp, userAgent, 1,
                pwdCheck.forceChange() ? "登录成功（需执行强制修改密码）" : "登录成功");

        return new LoginResultVO(accessToken, idleExpireMin, pwdCheck.forceChange(), pwdCheck.expireWarnDays());
    }

    /**
     * 查询当前登录用户的个人档案、所属角色名称、功能权限集合与可见动态菜单树。
     */
    public CurrentUserInfoVO getCurrentUserInfo() {
        LoginUser loginUser = SecurityContextUtils.getLoginUser();
        if (loginUser == null) {
            throw new BizException("当前未登录");
        }
        SysUser dbUser = userMapper.selectById(loginUser.getUserId());
        Long deptId = dbUser != null ? dbUser.getDeptId() : loginUser.getDeptId();
        String deptName = deptId != null
                ? deptService.mapDeptNamesByIds(Set.of(deptId)).get(deptId)
                : null;
        List<String> roleNames = rolePermService.listActiveRoleNamesByUserId(loginUser.getUserId());
        var menus = menuService.buildUserNavMenuTree(loginUser.getUserId(), loginUser.isSuperAdmin());
        String siteName = configService.getValue(SysConfigService.KEY_SITE_NAME, "可信管理平台");
        return new CurrentUserInfoVO(
                loginUser.getUserId(),
                deptId,
                deptName,
                loginUser.getUserAccount(),
                dbUser != null ? dbUser.getUserName() : loginUser.getUserName(),
                dbUser != null ? dbUser.getPhoneNumber() : null,
                dbUser != null ? dbUser.getEmailAddress() : null,
                dbUser != null ? dbUser.getAvatarUrl() : null,
                loginUser.isSuperAdmin(),
                loginUser.isBuiltinSuperAdmin(),
                loginUser.isSecurityGrantAdmin(),
                loginUser.isSuperAdmin() || loginUser.isDataScopeAll(),
                loginUser.getDataScopeDeptIds() == null ? Set.of() : loginUser.getDataScopeDeptIds(),
                loginUser.isPasswordChangeRequired(),
                loginUser.getRoleCodes(),
                roleNames,
                loginUser.getPermCodes(),
                menus,
                siteName);
    }

    /**
     * 个人修改登录密码（同时解除首次登录或口令超期带来的强制改密受限态）。
     * <p>
     * 副作用：事务提交后更新当前会话解除 {@code passwordChangeRequired}，并踢出该账号在其他设备上的旧会话。
     * </p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void changeMyPassword(ChangePasswordDTO dto) {
        LoginUser loginUser = SecurityContextUtils.getLoginUser();
        if (loginUser == null) {
            throw new BizException("未找到登录会话");
        }
        SysUser dbUser = userMapper.selectById(loginUser.getUserId());
        if (dbUser == null) {
            throw new BizException("用户账号不存在");
        }

        String oldPlain = serverCryptoService.decryptPasswordPayload(dto.getOldPasswordCipher());
        String newPlain = serverCryptoService.decryptPasswordPayload(dto.getNewPasswordCipher());

        if (!DigestUtils.verifyPasswordSm3(oldPlain, dbUser.getPasswordSalt(), dbUser.getPasswordHash())) {
            throw new BizException("当前原密码输入不正确");
        }
        if (oldPlain.equals(newPlain)) {
            throw new BizException("新密码不能与旧密码完全相同");
        }
        SysUserService.validatePasswordComplexity(newPlain, dbUser.getUserAccount());

        String newSalt = DigestUtils.generateSaltHex();
        String newHash = DigestUtils.hashPasswordSm3(newPlain, newSalt);
        LocalDateTime now = LocalDateTime.now();

        userMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, dbUser.getId())
                .set(SysUser::getPasswordSalt, newSalt)
                .set(SysUser::getPasswordHash, newHash)
                .set(SysUser::getPwdUpdateTime, now)
                .set(SysUser::getPwdResetFlag, 0)
                .set(SysUser::getUpdateTime, now));

        TransactionUtils.afterCommit(() -> {
            loginUser.setPasswordChangeRequired(false);
            tokenSessionManager.updateSessionUser(loginUser);
            tokenSessionManager.kickOtherSessions(
                    dbUser.getId(),
                    loginUser.getTokenId(),
                    "您的账号密码已修改，其他设备会话已自动安全退出，请重新登录");
        });
    }

    /**
     * 主动退出登录（注销服务端会话并关闭对应 SSE 通道，异步写入登出审计）。
     */
    public void logout(String clientIp, String userAgent) {
        LoginUser loginUser = SecurityContextUtils.getLoginUser();
        if (loginUser != null) {
            tokenSessionManager.removeSession(loginUser.getTokenId());
            auditService.recordLoginAuditAsync(loginUser.getUserAccount(), "LOGOUT", clientIp, userAgent, 1, "用户主动安全退出");
        }
    }

    private record PasswordCycleCheckResult(boolean forceChange, Long expireWarnDays) {
    }

    private void verifyCaptchaOnce(String captchaKey, String captchaCode, String account, String clientIp, String userAgent) {
        String expectedCaptcha = redisUtils.getAndDelete(CAPTCHA_CACHE_PREFIX + captchaKey.trim());
        if (expectedCaptcha == null) {
            throw new BizException("验证码已过期，请点击图片刷新验证码");
        }
        if (!expectedCaptcha.equalsIgnoreCase(captchaCode.trim())) {
            auditService.recordLoginAuditAsync(account, "CAPTCHA_FAIL", clientIp, userAgent, 0, "图形验证码计算错误");
            throw new BizException("验证码计算结果不正确");
        }
    }

    /** 若存量哈希为历史算法或低于当前默认迭代轮数，在验密通过后静默重哈希升级（不改变密码有效期基准） */
    private void rehashPasswordIfNeeded(SysUser user, String plainPassword) {
        if (!DigestUtils.needsPasswordRehash(user.getPasswordHash())) {
            return;
        }
        String upgradedSalt = DigestUtils.generateSaltHex();
        String upgradedHash = DigestUtils.hashPasswordSm3(plainPassword, upgradedSalt);
        userMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, user.getId())
                .set(SysUser::getPasswordSalt, upgradedSalt)
                .set(SysUser::getPasswordHash, upgradedHash));
        user.setPasswordSalt(upgradedSalt);
        user.setPasswordHash(upgradedHash);
    }

    private PasswordCycleCheckResult evaluatePasswordCycle(SysUser user, LocalDateTime now) {
        if (user.getPwdResetFlag() != null && user.getPwdResetFlag() == 1) {
            return new PasswordCycleCheckResult(true, null);
        }
        int cycleDays = configService.getIntValue(SysConfigService.KEY_PWD_CYCLE_DAYS, 90);
        if (cycleDays <= 0) {
            return new PasswordCycleCheckResult(false, null);
        }
        LocalDateTime basePwdTime = user.getPwdUpdateTime() != null ? user.getPwdUpdateTime() : user.getCreateTime();
        long usedDays = basePwdTime == null ? 0L : ChronoUnit.DAYS.between(basePwdTime, now);
        if (usedDays >= cycleDays) {
            return new PasswordCycleCheckResult(true, null);
        }
        long remainDays = cycleDays - usedDays;
        int warnThreshold = configService.getIntValue(SysConfigService.KEY_PWD_WARN_DAYS, 7);
        return new PasswordCycleCheckResult(false, remainDays <= warnThreshold ? remainDays : null);
    }

    private void handlePasswordMismatch(SysUser user, String clientIp, String userAgent, LocalDateTime now) {
        int maxRetry = configService.getIntValue(SysConfigService.KEY_PWD_MAX_RETRY, 5);
        int lockMinutes = configService.getIntValue(SysConfigService.KEY_PWD_LOCK_MINUTES, 15);

        String errKey = PWD_ERR_COUNTER_PREFIX + user.getId();
        boolean lockJustExpired = user.getLockExpireTime() != null && user.getLockExpireTime().isBefore(now);
        if (lockJustExpired) {
            clearPwdErrorCounterQuietly(user.getId());
        }
        int currentErr;
        try {
            long atomicErr = redisUtils.incrementWithWindow(errKey, Duration.ofMinutes(Math.max(30, lockMinutes * 2L)));
            int dbBase = lockJustExpired ? 0 : (user.getPwdErrorCount() == null ? 0 : user.getPwdErrorCount());
            currentErr = (int) Math.max(atomicErr, dbBase + 1L);
        } catch (Exception ignored) {
            int baseErr = lockJustExpired ? 0 : (user.getPwdErrorCount() == null ? 0 : user.getPwdErrorCount());
            currentErr = baseErr + 1;
        }

        if (currentErr >= maxRetry) {
            LocalDateTime lockUntil = now.plusMinutes(lockMinutes);
            userMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                    .eq(SysUser::getId, user.getId())
                    .set(SysUser::getPwdErrorCount, currentErr)
                    .set(SysUser::getLockExpireTime, lockUntil));
            clearPwdErrorCounterQuietly(user.getId());
            auditService.recordLoginAuditAsync(user.getUserAccount(), "ACCOUNT_LOCKED", clientIp, userAgent, 0,
                    "连续输错密码达 " + currentErr + " 次，自动锁定 " + lockMinutes + " 分钟");
            throw new BizException("密码连续输错已达 " + maxRetry + " 次，账号已被锁定 " + lockMinutes + " 分钟");
        }

        userMapper.update(null, new LambdaUpdateWrapper<SysUser>()
                .eq(SysUser::getId, user.getId())
                .set(SysUser::getPwdErrorCount, currentErr)
                .set(SysUser::getLockExpireTime, null));
        int remain = maxRetry - currentErr;
        auditService.recordLoginAuditAsync(user.getUserAccount(), "PWD_ERR", clientIp, userAgent, 0,
                "密码错误（第 " + currentErr + " 次，剩余 " + remain + " 次机会）");
        // 对外返回统一模糊文案，避免暴露剩余次数帮助外部枚举已存在账号
        throw new BizException("账号或密码不正确");
    }

    private void clearPwdErrorCounterQuietly(Long userId) {
        try {
            redisUtils.delete(PWD_ERR_COUNTER_PREFIX + userId);
        } catch (Exception ignored) {
        }
    }

    /** 按唯一索引列 user_account（结合逻辑删除）查询单条用户记录 */
    private SysUser findUserByAccount(String normalizedAccount) {
        return userMapper.selectOne(new LambdaQueryWrapper<SysUser>()
                .eq(SysUser::getUserAccount, normalizedAccount));
    }
}
