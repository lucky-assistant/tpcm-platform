package com.acjs.tpcm.framework.security;

import com.acjs.tpcm.common.crypto.DigestUtils;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.config.TpcmProperties;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.framework.sse.SseSessionManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Duration;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * {@link TokenSessionManager} 国密 HMAC-SM3 令牌签发与服务端 SM3 摘要存储回归测试
 */
@ExtendWith(MockitoExtension.class)
class TokenSessionManagerTest {

    @Mock
    private RedisUtils redisUtils;
    @Mock
    private SseSessionManager sseSessionManager;
    @Mock
    private ApplicationEventPublisher eventPublisher;

    private TokenSessionManager manager;

    @BeforeEach
    void setUp() {
        TpcmProperties props = new TpcmProperties();
        manager = new TokenSessionManager(redisUtils, sseSessionManager, eventPublisher, props);
    }

    @AfterEach
    void tearDown() {
        manager.shutdown();
    }

    @Test
    void shouldIssue64HexSm3TokenAndStoreDigestOnlyInRedis() {
        LoginUser user = new LoginUser();
        user.setUserId(10001L);
        user.setUserAccount("admin");
        user.setExpireMinutes(60);
        user.setIdleRenewalEnabled(true);

        String rawToken = manager.createSession(user);

        assertNotNull(rawToken);
        assertEquals(64, rawToken.length(), "HMAC-SM3 签发令牌应为 64 位十六进制串");
        String expectedDigest = DigestUtils.sm3Hex(rawToken);
        assertNotEquals(rawToken, expectedDigest);
        assertEquals(expectedDigest, user.getTokenId(), "LoginUser 内仅保留令牌摘要，绝不存储明文 Token");

        // Redis Key 前缀保持业务语义 tpcm:auth:token: 且仅以摘要作为键后缀
        verify(redisUtils).set(eq(TokenSessionManager.SESSION_KEY_PREFIX + expectedDigest), eq(user), any(Duration.class));
        verify(redisUtils).sAdd("tpcm:auth:user-tokens:10001", expectedDigest);

        // 认证校验传入原始 Bearer Token，内部自动按摘要查询 Redis
        when(redisUtils.get(TokenSessionManager.SESSION_KEY_PREFIX + expectedDigest, LoginUser.class)).thenReturn(user);
        LoginUser loaded = manager.getAndRefreshSession(rawToken, false);
        assertNotNull(loaded);
        assertEquals("admin", loaded.getUserAccount());

        // 退出登录支持传入原始 Token 或会话摘要，均能精准清理 Redis 与 SSE
        when(redisUtils.hasKey(TokenSessionManager.SESSION_KEY_PREFIX + rawToken)).thenReturn(false);
        manager.removeSession(rawToken);
        verify(redisUtils).delete(TokenSessionManager.SESSION_KEY_PREFIX + expectedDigest);
        verify(sseSessionManager).closeByToken(expectedDigest);
    }

    @Test
    void shouldKeepCurrentSessionDigestWhenKickingOtherDevices() {
        LoginUser user = new LoginUser();
        user.setUserId(10001L);
        user.setUserAccount("admin");
        user.setExpireMinutes(60);

        String rawToken = manager.createSession(user);
        String currentDigest = user.getTokenId();
        String otherDigest = DigestUtils.sm3Hex("other-device-token");

        when(redisUtils.sMembers("tpcm:auth:user-tokens:10001")).thenReturn(Set.of(currentDigest, otherDigest));
        when(redisUtils.delete(TokenSessionManager.SESSION_KEY_PREFIX + otherDigest)).thenReturn(true);

        int kicked = manager.kickOtherSessions(10001L, currentDigest, "已修改密码");
        assertEquals(1, kicked);
        verify(redisUtils, never()).delete(TokenSessionManager.SESSION_KEY_PREFIX + currentDigest);
        verify(sseSessionManager).sendForceLogoutAndClose(otherDigest, "已修改密码");
    }

    @Test
    void shouldEnforceAbsoluteSessionTimeoutAndPublishAuditEvent() {
        LoginUser user = new LoginUser();
        user.setUserId(10002L);
        user.setUserAccount("auditor");
        user.setLoginIp("10.0.0.12");
        user.setExpireMinutes(30);
        user.setAbsoluteExpireMinutes(720);
        user.setIdleRenewalEnabled(true);

        String rawToken = manager.createSession(user);
        String digest = user.getTokenId();
        assertTrue(user.getAbsoluteExpireAtMillis() > System.currentTimeMillis());

        // 模拟会话已越过绝对截止时间，请求侧拦截时应触发去重、推送专属退登并发布审计事件
        user.setAbsoluteExpireAtMillis(System.currentTimeMillis() - 1000L);
        when(redisUtils.get(TokenSessionManager.SESSION_KEY_PREFIX + digest, LoginUser.class)).thenReturn(user);
        when(redisUtils.setIfAbsent(eq("tpcm:auth:expired-audit:" + digest), eq("expired"), any(Duration.class)))
                .thenReturn(true);

        LoginUser loaded = manager.getAndRefreshSession(rawToken, false);
        assertNull(loaded);
        verify(redisUtils).delete(TokenSessionManager.SESSION_KEY_PREFIX + digest);
        verify(sseSessionManager).sendForceLogoutAndClose(eq(digest), contains("最长有效时长"));
        verify(eventPublisher).publishEvent(any(TokenSessionManager.SessionExpiredAuditEvent.class));
    }

    @Test
    void shouldUseAtomicSetIfPresentKeepTtlWhenUpdatingSessionUser() {
        LoginUser user = new LoginUser();
        user.setTokenId("session-digest-1");
        user.setUserName("新姓名");

        manager.updateSessionUser(user);

        verify(redisUtils).setIfPresentKeepTtl(TokenSessionManager.SESSION_KEY_PREFIX + "session-digest-1", user, 5L);
        verify(redisUtils, never()).set(anyString(), any(), any(Duration.class));
    }

    @Test
    void shouldExcludeExpiredSessionsInGetOnlineUserIdsAndCleanStaleIndex() {
        when(redisUtils.scanKeysByPrefix("tpcm:auth:user-tokens:"))
                .thenReturn(Set.of("tpcm:auth:user-tokens:2001", "tpcm:auth:user-tokens:2002"));
        when(redisUtils.sMembers("tpcm:auth:user-tokens:2001")).thenReturn(Set.of("dead-digest"));
        when(redisUtils.sMembers("tpcm:auth:user-tokens:2002")).thenReturn(Set.of("live-digest"));
        when(redisUtils.getExpireSeconds(TokenSessionManager.SESSION_KEY_PREFIX + "dead-digest")).thenReturn(-2L);
        when(redisUtils.getExpireSeconds(TokenSessionManager.SESSION_KEY_PREFIX + "live-digest")).thenReturn(600L);

        Set<Long> onlineIds = manager.getOnlineUserIds();

        assertFalse(onlineIds.contains(2001L));
        assertTrue(onlineIds.contains(2002L));
        verify(redisUtils).sRemove("tpcm:auth:user-tokens:2001", "dead-digest");
    }

    @Test
    void shouldSkipIdleRenewalOnBackgroundPollAndCapRenewalByAbsoluteTimeoutAcrossNodes() {
        LoginUser user = new LoginUser();
        user.setUserId(10003L);
        user.setUserAccount("ops");
        user.setExpireMinutes(30);
        user.setAbsoluteExpireMinutes(720);
        user.setIdleRenewalEnabled(true);

        String rawToken = manager.createSession(user);
        String digest = user.getTokenId();
        // 设定绝对到期仅剩约 5 分钟（远小于 30 分钟空闲时长）
        user.setAbsoluteExpireAtMillis(System.currentTimeMillis() + 300_000L);

        // 模拟请求路由到集群另一节点（无本地 tracker，触发 rebuildTrackerFromRedis 并解除续期节流）
        TokenSessionManager node2 = new TokenSessionManager(redisUtils, sseSessionManager, eventPublisher, new TpcmProperties());
        try {
            clearInvocations(redisUtils);
            when(redisUtils.get(TokenSessionManager.SESSION_KEY_PREFIX + digest, LoginUser.class)).thenReturn(user);
            when(redisUtils.getExpireSeconds(TokenSessionManager.SESSION_KEY_PREFIX + digest)).thenReturn(1200L);

            // 1. 后台轮询（isHeartbeat = true，对应 X-Background-Poll: 1）绝不能延长 Redis TTL
            assertNotNull(node2.getAndRefreshSession(rawToken, true));
            verify(redisUtils, never()).expire(eq(TokenSessionManager.SESSION_KEY_PREFIX + digest), any(Duration.class));

            // 2. 正常业务请求（isHeartbeat = false）应续期，且 TTL 严格受绝对剩余时间钳制（<= 300s + 5s 缓冲）
            var ttlCaptor = org.mockito.ArgumentCaptor.forClass(Duration.class);
            assertNotNull(node2.getAndRefreshSession(rawToken, false));
            verify(redisUtils, times(1)).expire(eq(TokenSessionManager.SESSION_KEY_PREFIX + digest), ttlCaptor.capture());
            long renewedSec = ttlCaptor.getValue().toSeconds();
            assertTrue(renewedSec > 0 && renewedSec <= 305L,
                    "跨节点滑动续期 TTL 必须受绝对到期上限截断，实际=" + renewedSec + "s");
        } finally {
            node2.shutdown();
        }
    }

    @Test
    void shouldDeduplicateExpiredAuditEventAndSupportUnlimitedAbsoluteTimeout() {
        // 1. absoluteExpireMinutes == 0 时不设绝对截止时间
        LoginUser unlimited = new LoginUser();
        unlimited.setUserId(10004L);
        unlimited.setUserAccount("long_runner");
        unlimited.setExpireMinutes(30);
        unlimited.setAbsoluteExpireMinutes(0);
        unlimited.setIdleRenewalEnabled(true);

        String unlimitedToken = manager.createSession(unlimited);
        assertEquals(0L, unlimited.getAbsoluteExpireAtMillis());
        when(redisUtils.get(TokenSessionManager.SESSION_KEY_PREFIX + unlimited.getTokenId(), LoginUser.class))
                .thenReturn(unlimited);
        assertNotNull(manager.getAndRefreshSession(unlimitedToken, true));

        // 2. 集群并发过期：去重键 setIfAbsent 返回 false 时不重复发布审计事件
        LoginUser expired = new LoginUser();
        expired.setUserId(10005L);
        expired.setUserAccount("dup_audit");
        expired.setExpireMinutes(30);
        expired.setAbsoluteExpireMinutes(60);
        String expiredToken = manager.createSession(expired);
        String expiredDigest = expired.getTokenId();
        expired.setAbsoluteExpireAtMillis(System.currentTimeMillis() - 1000L);
        when(redisUtils.get(TokenSessionManager.SESSION_KEY_PREFIX + expiredDigest, LoginUser.class))
                .thenReturn(expired);
        when(redisUtils.setIfAbsent(eq("tpcm:auth:expired-audit:" + expiredDigest), eq("expired"), any(Duration.class)))
                .thenReturn(false);

        assertNull(manager.getAndRefreshSession(expiredToken, false));
        verify(eventPublisher, never()).publishEvent(any(TokenSessionManager.SessionExpiredAuditEvent.class));
    }
}
