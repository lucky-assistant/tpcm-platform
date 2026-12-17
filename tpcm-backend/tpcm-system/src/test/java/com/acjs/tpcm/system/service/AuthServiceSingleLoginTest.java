package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.acjs.tpcm.common.crypto.DigestUtils;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.security.manager.ServerCryptoService;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.system.domain.dto.ChangePasswordDTO;
import com.acjs.tpcm.system.domain.entity.SysUser;
import com.acjs.tpcm.system.mapper.SysUserMapper;
import com.acjs.tpcm.system.support.ArithmeticCaptchaGenerator;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Collections;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * {@link AuthService} 同账号单处登录互踢（{@code security.token.single_login}）策略单元测试
 */
@ExtendWith(MockitoExtension.class)
class AuthServiceSingleLoginTest {

    @Mock
    private ArithmeticCaptchaGenerator captchaGenerator;
    @Mock
    private RedisUtils redisUtils;
    @Mock
    private ServerCryptoService serverCryptoService;
    @Mock
    private SysUserMapper userMapper;
    @Mock
    private SysRolePermService rolePermService;
    @Mock
    private SysMenuService menuService;
    @Mock
    private SysDeptService deptService;
    @Mock
    private SysConfigService configService;
    @Mock
    private TokenSessionManager tokenSessionManager;
    @Mock
    private SysAuditService auditService;

    private AuthService authService;

    @BeforeAll
    static void initMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
    }

    @BeforeEach
    void setUp() {
        authService = new AuthService(
                captchaGenerator, redisUtils, serverCryptoService, userMapper,
                rolePermService, menuService, deptService, configService,
                tokenSessionManager, auditService);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private SysUser sampleUser() {
        SysUser user = new SysUser();
        user.setId(10001L);
        user.setDeptId(100L);
        user.setUserAccount("admin");
        user.setUserName("超级管理员");
        user.setPwdResetFlag(0);
        return user;
    }

    private void stubCommonLoginDeps() {
        when(rolePermService.loadRoleAndPermCodesByUserId(10001L, 100L))
                .thenReturn(new SysRolePermService.UserRolePermBundle(
                        Set.of("super_admin"), Collections.emptySet(), true, false, Collections.emptySet()));
        when(configService.getIntValue(
                SysConfigService.KEY_TOKEN_EXPIRE_MIN, SysConfigService.DEFAULT_TOKEN_EXPIRE_MINUTES))
                .thenReturn(SysConfigService.DEFAULT_TOKEN_EXPIRE_MINUTES);
        when(configService.getIntValue(
                SysConfigService.KEY_TOKEN_ABSOLUTE_EXPIRE_MIN, SysConfigService.DEFAULT_TOKEN_ABSOLUTE_EXPIRE_MINUTES))
                .thenReturn(SysConfigService.DEFAULT_TOKEN_ABSOLUTE_EXPIRE_MINUTES);
        when(configService.getBooleanValue(SysConfigService.KEY_TOKEN_IDLE_RENEWAL, true)).thenReturn(true);
        when(tokenSessionManager.createSession(any(LoginUser.class))).thenAnswer(inv -> {
            LoginUser lu = inv.getArgument(0);
            lu.setTokenId("new-session-digest");
            return "raw-sm3-access-token";
        });
    }

    @Test
    void shouldAllowConcurrentLoginsWhenSingleLoginDisabled() {
        stubCommonLoginDeps();
        when(configService.getBooleanValue(SysConfigService.KEY_TOKEN_SINGLE_LOGIN, false)).thenReturn(false);

        authService.issueTokenForVerifiedUser(sampleUser(), "10.0.0.8", "Mozilla/5.0", true);

        verify(tokenSessionManager, never()).kickOtherSessions(anyLong(), anyString(), anyString());
    }

    @Test
    void shouldKickPriorSessionsAndKeepCurrentDigestWhenSingleLoginEnabled() {
        stubCommonLoginDeps();
        when(configService.getBooleanValue(SysConfigService.KEY_TOKEN_SINGLE_LOGIN, false)).thenReturn(true);

        authService.issueTokenForVerifiedUser(sampleUser(), "10.0.0.9", "Mozilla/5.0", true);

        verify(tokenSessionManager, times(1))
                .kickOtherSessions(eq(10001L), eq("new-session-digest"), contains("10.0.0.9"));
    }

    @Test
    void shouldRunFullChangeMyPasswordBusinessFlowAndKickOtherDevices() {
        LoginUser session = new LoginUser();
        session.setUserId(10001L);
        session.setUserAccount("zhangsan");
        session.setTokenId("cur-digest");
        session.setPasswordChangeRequired(true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(session, null, Collections.emptyList()));

        String oldSalt = DigestUtils.generateSaltHex();
        String oldHash = DigestUtils.hashPasswordSm3("OldPass@2026", oldSalt, 1000);
        SysUser dbUser = new SysUser();
        dbUser.setId(10001L);
        dbUser.setUserAccount("zhangsan");
        dbUser.setPasswordSalt(oldSalt);
        dbUser.setPasswordHash(oldHash);
        when(userMapper.selectById(10001L)).thenReturn(dbUser);

        // 1. 原密码错误 -> 拦截
        when(serverCryptoService.decryptPasswordPayload("old_bad")).thenReturn("Wrong@2026");
        when(serverCryptoService.decryptPasswordPayload("new_ok")).thenReturn("NewPass@2026");
        ChangePasswordDTO badOld = new ChangePasswordDTO();
        badOld.setOldPasswordCipher("old_bad");
        badOld.setNewPasswordCipher("new_ok");
        assertThrows(BizException.class, () -> authService.changeMyPassword(badOld));

        // 2. 新密码与旧密码相同 -> 拦截
        when(serverCryptoService.decryptPasswordPayload("old_ok")).thenReturn("OldPass@2026");
        ChangePasswordDTO samePwd = new ChangePasswordDTO();
        samePwd.setOldPasswordCipher("old_ok");
        samePwd.setNewPasswordCipher("old_ok");
        assertThrows(BizException.class, () -> authService.changeMyPassword(samePwd));

        // 3. 新密码包含登录账号 -> 拦截
        when(serverCryptoService.decryptPasswordPayload("new_with_acct")).thenReturn("ZhangSan@2026");
        ChangePasswordDTO acctPwd = new ChangePasswordDTO();
        acctPwd.setOldPasswordCipher("old_ok");
        acctPwd.setNewPasswordCipher("new_with_acct");
        assertThrows(BizException.class, () -> authService.changeMyPassword(acctPwd));
        verify(userMapper, never()).update(any(), any());

        // 4. 合法修改 -> 更新数据库、解除强制改密标记、同步当前会话并踢出其他设备
        ChangePasswordDTO okDto = new ChangePasswordDTO();
        okDto.setOldPasswordCipher("old_ok");
        okDto.setNewPasswordCipher("new_ok");
        authService.changeMyPassword(okDto);

        verify(userMapper, times(1)).update(isNull(), any());
        assertFalse(session.isPasswordChangeRequired());
        verify(tokenSessionManager).updateSessionUser(session);
        verify(tokenSessionManager).kickOtherSessions(eq(10001L), eq("cur-digest"), contains("已修改"));
    }
}
