package com.acjs.tpcm.system.support;

import com.acjs.tpcm.system.service.ScheduleJobBootstrapService;
import com.acjs.tpcm.system.service.SysScheduleJobService;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;

import java.nio.charset.StandardCharsets;

/**
 * 定时任务多节点 Redis Pub/Sub 配置同步监听器
 * <p>
 * 直接复用框架层统一的 {@code tpcmRedisMessageListenerContainer}（有界线程池、单长连接），零新增连接开销：
 * 当任一节点在运维台修改任务周期、参数或启停状态时，通过 {@value SysScheduleJobService#JOB_SYNC_CHANNEL}
 * 广播，其余节点收到后自动重载本地 Quartz 内存调度器。
 * </p>
 */
@Configuration
public class ScheduleJobSyncConfig {

    private static final Logger log = LoggerFactory.getLogger(ScheduleJobSyncConfig.class);

    private final RedisMessageListenerContainer listenerContainer;
    private final ScheduleJobBootstrapService bootstrapService;

    public ScheduleJobSyncConfig(
            @Qualifier("tpcmRedisMessageListenerContainer") RedisMessageListenerContainer listenerContainer,
            ScheduleJobBootstrapService bootstrapService) {
        this.listenerContainer = listenerContainer;
        this.bootstrapService = bootstrapService;
    }

    @PostConstruct
    public void registerJobSyncListener() {
        MessageListener listener = (message, pattern) -> {
            String raw = new String(message.getBody(), StandardCharsets.UTF_8).trim();
            // 兼容 StringRedisTemplate 直接写入或 JSON 字符串带引号的场景
            if (raw.startsWith("\"") && raw.endsWith("\"") && raw.length() >= 2) {
                raw = raw.substring(1, raw.length() - 1);
            }
            if (raw.startsWith(SysScheduleJobService.CURRENT_NODE_ID + "|")
                    || raw.equals(SysScheduleJobService.CURRENT_NODE_ID)) {
                return;
            }
            log.info("收到集群定时任务同步广播 [{}]，开始刷新本节点 Quartz 调度器", raw);
            try {
                bootstrapService.reloadAllJobsFromDatabase();
            } catch (Exception e) {
                log.error("响应集群定时任务同步广播重载失败: {}", e.getMessage());
            }
        };
        listenerContainer.addMessageListener(listener, ChannelTopic.of(SysScheduleJobService.JOB_SYNC_CHANNEL));
    }
}
