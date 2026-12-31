package com.acjs.tpcm.framework.sse;

import com.acjs.tpcm.common.utils.JsonUtils;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * SSE（Server-Sent Events）实时长连接会话池与消息推送中心
 * <p>
 * 功能职责：
 * 1. 按单 Token 标识（{@code tokenId}）与用户 ID（{@code userId}）双维度管理活跃 {@link SseEmitter}，
 *    支持同一浏览器多标签页共存（单 Token 上限 {@value #MAX_CONNECTIONS_PER_TOKEN} 个连接，超出时淘汰最旧连接），避免多标签页互相踢下线引发频繁重连；
 * 2. 支持单会话精准推送（如 Token 超时强制退出）、单用户多标签页广播、全站在线广播（如右下角系统通知）；
 * 3. 内置每 25 秒自动发送保活心跳帧，防止 Nginx 或防火墙因空闲超时断开长连接；
 * 4. 支持应用优雅停机时主动关闭释放全部 SSE 连接。
 * </p>
 */
@Component
public class SseSessionManager {

    private static final Logger log = LoggerFactory.getLogger(SseSessionManager.class);

    /**
     * 跨节点 SSE 推送与强制退登同步的 Redis Pub/Sub 频道名
     */
    public static final String SSE_DISPATCH_CHANNEL = "tpcm:topic:sse-dispatch";

    /**
     * 当前 JVM 节点唯一标识（用于在集群广播回环中跳过本机重复投递）
     */
    public static final String CURRENT_NODE_ID = UUID.randomUUID().toString().replace("-", "").substring(0, 12);

    /**
     * SseEmitter 超时时间设为 0L（不超时，由服务端会话生命周期与心跳统一管控）
     */
    private static final long NO_TIMEOUT = 0L;

    /**
     * 单个 Token 允许同时持有的最大标签页 SSE 连接数（防异常重连或资源耗尽）
     */
    private static final int MAX_CONNECTIONS_PER_TOKEN = 8;

    /**
     * tokenId -> 同会话下多个活跃标签页连接集合
     */
    private final Map<String, CopyOnWriteArrayList<SseClientHolder>> tokenEmitterMap = new ConcurrentHashMap<>();

    private final ScheduledExecutorService heartbeatExecutor;

    /**
     * 可选的跨节点分发钩子（由 {@link SseClusterSyncConfig} 自动挂载 Redis Pub/Sub；单测或单机无须依赖外部组件）
     */
    private volatile Consumer<SseDispatchPacket> clusterPublisher;

    private record SseClientHolder(Long userId, String tokenId, Set<String> permCodes, SseEmitter emitter) {
    }

    /**
     * 跨节点 SSE 指令广播载荷
     */
    public static class SseDispatchPacket {
        public static final String ACTION_FORCE_LOGOUT = "FORCE_LOGOUT";
        public static final String ACTION_CLOSE_TOKEN = "CLOSE_TOKEN";
        public static final String ACTION_SEND_USER = "SEND_USER";
        public static final String ACTION_BROADCAST = "BROADCAST";
        public static final String ACTION_BROADCAST_PERM = "BROADCAST_PERM";

        private String nodeId;
        private String action;
        private String tokenId;
        private Long userId;
        private String requiredPerm;
        private String reason;
        private SseMessage message;

        public SseDispatchPacket() {
        }

        public static SseDispatchPacket of(String action, String tokenId, Long userId, String reason, SseMessage message) {
            return ofPerm(action, tokenId, userId, null, reason, message);
        }

        public static SseDispatchPacket ofPerm(String action, String tokenId, Long userId, String requiredPerm, String reason, SseMessage message) {
            SseDispatchPacket p = new SseDispatchPacket();
            p.setNodeId(CURRENT_NODE_ID);
            p.setAction(action);
            p.setTokenId(tokenId);
            p.setUserId(userId);
            p.setRequiredPerm(requiredPerm);
            p.setReason(reason);
            p.setMessage(message);
            return p;
        }

        public String getNodeId() { return nodeId; }
        public void setNodeId(String nodeId) { this.nodeId = nodeId; }
        public String getAction() { return action; }
        public void setAction(String action) { this.action = action; }
        public String getTokenId() { return tokenId; }
        public void setTokenId(String tokenId) { this.tokenId = tokenId; }
        public Long getUserId() { return userId; }
        public void setUserId(Long userId) { this.userId = userId; }
        public String getRequiredPerm() { return requiredPerm; }
        public void setRequiredPerm(String requiredPerm) { this.requiredPerm = requiredPerm; }
        public String getReason() { return reason; }
        public void setReason(String reason) { this.reason = reason; }
        public SseMessage getMessage() { return message; }
        public void setMessage(SseMessage message) { this.message = message; }
    }

    public void setClusterPublisher(Consumer<SseDispatchPacket> clusterPublisher) {
        this.clusterPublisher = clusterPublisher;
    }

    public SseSessionManager() {
        this.heartbeatExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "tpcm-sse-heartbeat");
            t.setDaemon(true);
            return t;
        });
        this.heartbeatExecutor.scheduleAtFixedRate(this::sendHeartbeatToAll, 25, 25, TimeUnit.SECONDS);
    }

    /**
     * 建立新的 SSE 订阅连接（同一 Token 多标签页共存，原子注册并先绑定生命周期回调防止并发孤儿泄漏）
     */
    public SseEmitter connect(Long userId, String tokenId) {
        return connect(userId, tokenId, Set.of());
    }

    public SseEmitter connect(Long userId, String tokenId, Set<String> permCodes) {
        if (tokenId == null || tokenId.isBlank()) {
            throw new IllegalArgumentException("tokenId 不能为空");
        }
        Set<String> safePerms = (permCodes == null || permCodes.isEmpty()) ? Set.of() : Set.copyOf(permCodes);
        SseEmitter emitter = new SseEmitter(NO_TIMEOUT);
        SseClientHolder holder = new SseClientHolder(userId, tokenId, safePerms, emitter);
        // 先绑定清理回调再发布到注册表，避免连接在发布后、回调绑定前被并发关闭导致映射表残留
        emitter.onCompletion(() -> removeHolder(tokenId, holder));
        emitter.onTimeout(() -> removeHolder(tokenId, holder));
        emitter.onError(ex -> removeHolder(tokenId, holder));

        List<SseClientHolder> evicted = new ArrayList<>();
        tokenEmitterMap.compute(tokenId, (k, list) -> {
            evicted.clear();
            CopyOnWriteArrayList<SseClientHolder> target = (list == null) ? new CopyOnWriteArrayList<>() : list;
            while (target.size() >= MAX_CONNECTIONS_PER_TOKEN) {
                evicted.add(target.remove(0));
            }
            target.add(holder);
            return target;
        });

        // 在 ConcurrentHashMap 桶锁外关闭被淘汰连接，避免 onCompletion 回调触发同键重入更新
        for (SseClientHolder old : evicted) {
            completeQuietly(old);
        }

        // 立即发送握手成功帧
        SseMessage welcome = new SseMessage();
        welcome.setEventType(SseMessage.EVENT_CONNECTED);
        welcome.setLevel("info");
        welcome.setTitle("实时通道已连接");
        welcome.setContent("SSE 实时通知通道已就绪");
        sendInternal(holder, welcome);

        log.debug("SSE 客户端已连接: userId={}, 当前在线Token数={}, 当前总连接数={}",
                userId, tokenEmitterMap.size(), getActiveConnectionCount());
        return emitter;
    }

    /**
     * 向指定 Token 会话的所有标签页精准推送强制退出消息并立即关闭连接（自动同步至集群其他节点）
     */
    public void sendForceLogoutAndClose(String tokenId, String reason) {
        if (tokenId == null) {
            return;
        }
        sendForceLogoutAndCloseLocal(tokenId, reason);
        publishClusterPacket(SseDispatchPacket.of(SseDispatchPacket.ACTION_FORCE_LOGOUT, tokenId, null, reason, null));
    }

    /**
     * 仅在本节点执行强制退登推送并关闭连接（供集群广播消费端调用，避免二次广播）
     */
    public void sendForceLogoutAndCloseLocal(String tokenId, String reason) {
        if (tokenId == null) {
            return;
        }
        List<SseClientHolder> holders = tokenEmitterMap.remove(tokenId);
        if (holders != null && !holders.isEmpty()) {
            SseMessage msg = SseMessage.forceLogout(reason);
            String json = JsonUtils.toWebSafeJson(msg);
            for (SseClientHolder holder : holders) {
                sendPreparedJson(holder, msg.getEventType(), json);
                completeQuietly(holder);
            }
        }
    }

    /**
     * 向指定用户的所有活跃浏览器页面推送右下角消息弹窗（自动同步至集群其他节点）
     */
    public void sendToUser(Long userId, SseMessage message) {
        if (userId == null || message == null) {
            return;
        }
        sendToUserLocal(userId, message);
        publishClusterPacket(SseDispatchPacket.of(SseDispatchPacket.ACTION_SEND_USER, null, userId, null, message));
    }

    /**
     * 仅在本节点向指定用户推送 SSE 消息
     */
    public void sendToUserLocal(Long userId, SseMessage message) {
        if (userId == null || message == null) {
            return;
        }
        String json = null;
        for (List<SseClientHolder> holders : tokenEmitterMap.values()) {
            for (SseClientHolder holder : holders) {
                if (userId.equals(holder.userId())) {
                    if (json == null) {
                        json = JsonUtils.toWebSafeJson(message);
                    }
                    sendPreparedJson(holder, message.getEventType(), json);
                }
            }
        }
    }

    /**
     * 向全站所有当前在线用户广播右下角消息弹窗（自动同步至集群其他节点）
     */
    public int broadcast(SseMessage message) {
        if (message == null) {
            return 0;
        }
        int count = broadcastLocal(message);
        publishClusterPacket(SseDispatchPacket.of(SseDispatchPacket.ACTION_BROADCAST, null, null, null, message));
        return count;
    }

    /**
     * 仅在本节点执行全站 SSE 广播
     */
    public int broadcastLocal(SseMessage message) {
        if (message == null) {
            return 0;
        }
        if (tokenEmitterMap.isEmpty()) {
            return 0;
        }
        String json = JsonUtils.toWebSafeJson(message);
        int count = 0;
        for (List<SseClientHolder> holders : tokenEmitterMap.values()) {
            for (SseClientHolder holder : holders) {
                if (sendPreparedJson(holder, message.getEventType(), json)) {
                    count++;
                }
            }
        }
        return count;
    }

    /**
     * 按权限码向持有对应权限（或全站通配 {@code *:*:*}）的在线会话广播，严格遵守三员分立边界。
     */
    public int broadcastByPerm(String requiredPerm, SseMessage message) {
        if (message == null || requiredPerm == null || requiredPerm.isBlank()) {
            return 0;
        }
        int count = broadcastByPermLocal(requiredPerm, message);
        publishClusterPacket(SseDispatchPacket.ofPerm(
                SseDispatchPacket.ACTION_BROADCAST_PERM, null, null, requiredPerm, null, message));
        return count;
    }

    public int broadcastByPermLocal(String requiredPerm, SseMessage message) {
        if (message == null || requiredPerm == null || requiredPerm.isBlank() || tokenEmitterMap.isEmpty()) {
            return 0;
        }
        String json = JsonUtils.toWebSafeJson(message);
        int count = 0;
        for (List<SseClientHolder> holders : tokenEmitterMap.values()) {
            for (SseClientHolder holder : holders) {
                Set<String> perms = holder.permCodes();
                if (perms != null && (perms.contains("*:*:*") || perms.contains(requiredPerm))) {
                    if (sendPreparedJson(holder, message.getEventType(), json)) {
                        count++;
                    }
                }
            }
        }
        return count;
    }

    /**
     * 主动关闭指定 Token 下的所有 SSE 连接（自动同步至集群其他节点）
     */
    public void closeByToken(String tokenId) {
        if (tokenId == null) {
            return;
        }
        closeByTokenLocal(tokenId);
        publishClusterPacket(SseDispatchPacket.of(SseDispatchPacket.ACTION_CLOSE_TOKEN, tokenId, null, null, null));
    }

    /**
     * 仅在本节点关闭指定 Token 下的 SSE 连接
     */
    public void closeByTokenLocal(String tokenId) {
        if (tokenId == null) {
            return;
        }
        List<SseClientHolder> removed = tokenEmitterMap.remove(tokenId);
        if (removed != null) {
            for (SseClientHolder holder : removed) {
                completeQuietly(holder);
            }
        }
    }

    private void publishClusterPacket(SseDispatchPacket packet) {
        Consumer<SseDispatchPacket> publisher = this.clusterPublisher;
        if (publisher == null) {
            return;
        }
        try {
            publisher.accept(packet);
        } catch (Exception ex) {
            log.warn("发布 SSE 集群同步事件失败（本节点已生效）: {}", ex.getMessage());
        }
    }

    public Set<String> getActiveTokenIds() {
        return tokenEmitterMap.keySet();
    }

    public int getActiveConnectionCount() {
        int total = 0;
        for (List<SseClientHolder> holders : tokenEmitterMap.values()) {
            total += holders.size();
        }
        return total;
    }

    private void removeHolder(String tokenId, SseClientHolder holder) {
        tokenEmitterMap.computeIfPresent(tokenId, (k, list) -> {
            list.remove(holder);
            return list.isEmpty() ? null : list;
        });
    }

    private void completeQuietly(SseClientHolder holder) {
        if (holder == null) {
            return;
        }
        try {
            holder.emitter().complete();
        } catch (Exception ignored) {
        }
    }

    private void sendHeartbeatToAll() {
        if (tokenEmitterMap.isEmpty()) {
            return;
        }
        try {
            SseMessage hb = new SseMessage();
            hb.setEventType(SseMessage.EVENT_HEARTBEAT);
            hb.setContent("ping");
            String json = JsonUtils.toWebSafeJson(hb);
            for (List<SseClientHolder> holders : tokenEmitterMap.values()) {
                for (SseClientHolder holder : holders) {
                    sendPreparedJson(holder, hb.getEventType(), json);
                }
            }
        } catch (Exception ex) {
            log.warn("SSE 定时保活心跳发送异常（不影响后续周期）: {}", ex.getMessage());
        }
    }

    private boolean sendInternal(SseClientHolder holder, SseMessage message) {
        return sendPreparedJson(holder, message.getEventType(), JsonUtils.toWebSafeJson(message));
    }

    private boolean sendPreparedJson(SseClientHolder holder, String eventType, String json) {
        try {
            holder.emitter().send(SseEmitter.event()
                    .name(eventType)
                    .data(json, MediaType.APPLICATION_JSON));
            return true;
        } catch (IOException | IllegalStateException ex) {
            removeHolder(holder.tokenId(), holder);
            completeQuietly(holder);
            return false;
        }
    }

    @PreDestroy
    public void shutdown() {
        heartbeatExecutor.shutdownNow();
        for (List<SseClientHolder> holders : tokenEmitterMap.values()) {
            for (SseClientHolder holder : holders) {
                completeQuietly(holder);
            }
        }
        tokenEmitterMap.clear();
    }
}
