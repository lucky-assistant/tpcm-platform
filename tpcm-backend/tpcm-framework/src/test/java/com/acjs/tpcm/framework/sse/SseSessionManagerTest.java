package com.acjs.tpcm.framework.sse;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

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
}
