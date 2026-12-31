package com.acjs.tpcm.framework.sse;

import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 全站统一 Redis Pub/Sub 集群同步监听器容器与 SSE 跨节点同步配置
 * <p>
 * 架构收敛：
 * 1. 全站共用唯一 {@link RedisMessageListenerContainer} Bean 并绑定由 Spring 托管生命周期的有界线程池，避免重复占用长连接与停机泄漏；
 * 2. 单机部署零额外负担；多节点集群时，任一节点的 SSE 踢人、单点互踢、登出及站内通知自动广播至全集群节点；
 * 3. 其他业务同步监听器（如定时任务配置同步 {@code ScheduleJobSyncConfig}）直接向本容器追加订阅频道即可。
 * </p>
 */
@Configuration
public class SseClusterSyncConfig {

    private static final Logger log = LoggerFactory.getLogger(SseClusterSyncConfig.class);

    /**
     * Redis Pub/Sub 专用有界线程池（交由 Spring 容器统一管理初始化与优雅停机销毁，
     * 核心线程数设为 4，确保长期驻留的订阅监听线程之外仍保留充足的消息分发并发度）。
     */
    @Bean(name = "tpcmRedisPubSubExecutor")
    public ThreadPoolTaskExecutor tpcmRedisPubSubExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(8);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("tpcm-redis-pubsub-");
        executor.setDaemon(true);
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(5);
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        return executor;
    }

    @Bean(name = "tpcmRedisMessageListenerContainer")
    public RedisMessageListenerContainer tpcmRedisMessageListenerContainer(
            RedisConnectionFactory connectionFactory,
            RedisUtils redisUtils,
            SseSessionManager sseSessionManager,
            TokenSessionManager tokenSessionManager,
            @Qualifier("tpcmRedisPubSubExecutor") ThreadPoolTaskExecutor pubSubExecutor) {
        sseSessionManager.setClusterPublisher(
                packet -> redisUtils.publish(SseSessionManager.SSE_DISPATCH_CHANNEL, packet));

        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.setTaskExecutor(pubSubExecutor);
        container.setErrorHandler(ex -> log.warn("Redis Pub/Sub 消费监听异常: {}", ex.getMessage()));

        MessageListener listener = (message, pattern) -> {
            try {
                String json = new String(message.getBody(), StandardCharsets.UTF_8).trim();
                SseSessionManager.SseDispatchPacket packet =
                        JsonUtils.parseObject(json, SseSessionManager.SseDispatchPacket.class);
                if (packet == null || SseSessionManager.CURRENT_NODE_ID.equals(packet.getNodeId())) {
                    return;
                }
                dispatchRemotePacket(packet, sseSessionManager, tokenSessionManager);
            } catch (Exception ex) {
                log.warn("处理跨节点 SSE 同步广播异常: {}", ex.getMessage());
            }
        };
        container.addMessageListener(listener, ChannelTopic.of(SseSessionManager.SSE_DISPATCH_CHANNEL));
        return container;
    }

    static void dispatchRemotePacket(
            SseSessionManager.SseDispatchPacket packet,
            SseSessionManager sseSessionManager,
            TokenSessionManager tokenSessionManager) {
        if (packet == null || packet.getAction() == null) {
            return;
        }
        switch (packet.getAction()) {
            case SseSessionManager.SseDispatchPacket.ACTION_FORCE_LOGOUT -> {
                tokenSessionManager.evictLocalTracker(packet.getTokenId());
                sseSessionManager.sendForceLogoutAndCloseLocal(packet.getTokenId(), packet.getReason());
            }
            case SseSessionManager.SseDispatchPacket.ACTION_CLOSE_TOKEN -> {
                tokenSessionManager.evictLocalTracker(packet.getTokenId());
                sseSessionManager.closeByTokenLocal(packet.getTokenId());
            }
            case SseSessionManager.SseDispatchPacket.ACTION_SEND_USER ->
                    sseSessionManager.sendToUserLocal(packet.getUserId(), packet.getMessage());
            case SseSessionManager.SseDispatchPacket.ACTION_BROADCAST ->
                    sseSessionManager.broadcastLocal(packet.getMessage());
            case SseSessionManager.SseDispatchPacket.ACTION_BROADCAST_PERM ->
                    sseSessionManager.broadcastByPermLocal(packet.getRequiredPerm(), packet.getMessage());
            default -> log.debug("忽略未知跨节点 SSE 指令类型: {}", packet.getAction());
        }
    }
}
