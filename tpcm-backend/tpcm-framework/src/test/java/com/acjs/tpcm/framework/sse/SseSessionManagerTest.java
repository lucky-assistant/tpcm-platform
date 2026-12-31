package com.acjs.tpcm.framework.sse;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link SseSessionManager} 多标签页共存、单 Token 连接上限与强制下线回归测试
 */
class SseSessionManagerTest {

    private final SseSessionManager manager = new SseSessionManager();

    @AfterEach
    void tearDown() {
        manager.shutdown();
    }

    @Test
    void shouldAllowMultipleTabsPerTokenAndEnforceUpperBound() {
        SseEmitter tab1 = manager.connect(10001L, "tok-multi");
        SseEmitter tab2 = manager.connect(10001L, "tok-multi");
        assertNotNull(tab1);
        assertNotNull(tab2);
        assertEquals(2, manager.getActiveConnectionCount(), "同一 Token 多标签页应共存而不互踢");
        assertTrue(manager.getActiveTokenIds().contains("tok-multi"));

        // 超过单 Token 8 连接上限时自动淘汰最旧连接，总连接数维持上限不泄漏
        for (int i = 0; i < 10; i++) {
            manager.connect(10001L, "tok-multi");
        }
        assertEquals(8, manager.getActiveConnectionCount());

        manager.closeByToken("tok-multi");
        assertEquals(0, manager.getActiveConnectionCount());
        assertFalse(manager.getActiveTokenIds().contains("tok-multi"));
    }

    @Test
    void shouldPublishClusterDispatchPacketsWhenPublisherHookConfigured() {
        java.util.List<SseSessionManager.SseDispatchPacket> published = new java.util.ArrayList<>();
        manager.setClusterPublisher(published::add);

        manager.connect(10002L, "tok-cluster");
        manager.sendForceLogoutAndClose("tok-cluster", "单点互踢");

        assertEquals(0, manager.getActiveConnectionCount());
        assertEquals(1, published.size());
        assertEquals(SseSessionManager.SseDispatchPacket.ACTION_FORCE_LOGOUT, published.get(0).getAction());
        assertEquals("tok-cluster", published.get(0).getTokenId());
        assertEquals(SseSessionManager.CURRENT_NODE_ID, published.get(0).getNodeId());
    }

    @Test
    void shouldRejectBlankTokenIdOnConnect() {
        assertThrows(IllegalArgumentException.class, () -> manager.connect(10001L, null));
        assertThrows(IllegalArgumentException.class, () -> manager.connect(10001L, "   "));
    }

    @Test
    void shouldFilterBroadcastByPermissionAndEmitClusterPermPacket() {
        List<SseSessionManager.SseDispatchPacket> published = new ArrayList<>();
        manager.setClusterPublisher(published::add);

        // 模拟超管 + 三员 4 类权限会话
        manager.connect(1L, "tok-super", Set.of("*:*:*"));
        manager.connect(2L, "tok-sec", Set.of("sys:config:view", "sys:audit:view"));
        manager.connect(3L, "tok-aud", Set.of("sys:audit:view"));
        manager.connect(4L, "tok-sys", Set.of("sys:user:view"));

        SseMessage cfgMsg = SseMessage.cornerNotify("warning", "配置提醒", "内容", false, "/system/config", "去查看");
        int cfgSent = manager.broadcastByPerm("sys:config:view", cfgMsg);
        assertEquals(2, cfgSent, "仅 super_admin 与 sec_admin 应收到配置提醒");
        assertEquals(1, published.size());
        assertEquals(SseSessionManager.SseDispatchPacket.ACTION_BROADCAST_PERM, published.get(0).getAction());
        assertEquals("sys:config:view", published.get(0).getRequiredPerm());

        SseMessage auditMsg = SseMessage.cornerNotify("danger", "审计告警", "内容", false, "/audit/logs", "查看审计");
        int auditSent = manager.broadcastByPermLocal("sys:audit:view", auditMsg);
        assertEquals(3, auditSent, "仅 super_admin、sec_admin 与 aud_admin 应收到审计告警，sys_admin 不接收");
    }
}
