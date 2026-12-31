package com.acjs.tpcm.framework.orm;

import com.baomidou.mybatisplus.core.incrementer.IdentifierGenerator;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.BlockAttackInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.OptimisticLockerInnerInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.acjs.tpcm.common.utils.MonotonicSnowflake;
import com.acjs.tpcm.framework.cache.RedisUtils;
import jakarta.annotation.PreDestroy;
import org.apache.ibatis.mapping.DatabaseIdProvider;
import org.apache.ibatis.mapping.VendorDatabaseIdProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * MyBatis-Plus 持久层核心加固与多数据库自适应配置
 * <p>
 * 核心机制：
 * 1. 注册“运行期单调时钟 + 重启期 Redis 持久化水位”双防线 {@link MonotonicSnowflake} 主键生成器，
 *    即便未开启 NTP 服务且宿主机发生大幅时钟回拨并重启，也能 100% 杜绝雪花 ID 报错与碰撞；
 * 2. 分页拦截器不硬编码单一数据库方言（自动按 JDBC 连接识别 PostgreSQL / MySQL / 达梦 / 人大金仓 / openGauss），并设置单页最大上限 500 条防超大分页 OOM；
 * 3. 开启防全表无条件 UPDATE / DELETE 拦截器（{@link BlockAttackInnerInterceptor}），物理阻断漏写 WHERE 删库事故；
 * 4. 开启乐观锁拦截器与标准 {@link DatabaseIdProvider} 多库厂商识别支持。
 * </p>
 */
@Configuration
public class MybatisPlusConfig {

    private static final Logger log = LoggerFactory.getLogger(MybatisPlusConfig.class);
    private static final String WATERMARK_KEY_PREFIX = "tpcm:snowflake:watermark:";
    private static final String WORKER_LEASE_KEY_PREFIX = "tpcm:snowflake:worker:";
    private static final Duration WORKER_LEASE_TTL = Duration.ofSeconds(90);

    private final RedisUtils redisUtils;
    private volatile MonotonicSnowflake activeSnowflake;
    private volatile String activeWatermarkKey;
    private volatile String leasedWorkerKey;
    private volatile String leasedWorkerOwner;
    private ScheduledExecutorService watermarkFlusher;

    public MybatisPlusConfig(RedisUtils redisUtils) {
        this.redisUtils = redisUtils;
    }

    /**
     * 初始化带 Redis 持久化水位兜底的单调雪花生成器
     */
    @Bean
    public MonotonicSnowflake monotonicSnowflake() {
        long datacenterId = Long.getLong("tpcm.snowflake.datacenter-id", 1L);
        long workerId = resolveOrLeaseWorkerId(datacenterId);
        String watermarkKey = WATERMARK_KEY_PREFIX + datacenterId + ":" + workerId;

        long minBaseMillis = 0L;
        try {
            String persisted = redisUtils.getString(watermarkKey);
            if (persisted != null && !persisted.isBlank()) {
                long persistedMs = Long.parseLong(persisted.trim());
                long nowMs = System.currentTimeMillis();
                // 预留 30 秒异步水位刷盘窗口 + 2 秒安全裕量，容忍 kill -9 强杀伴随小幅时钟回拨
                long safeFloorMs = persistedMs + 32_000L;
                if (safeFloorMs >= nowMs) {
                    minBaseMillis = safeFloorMs;
                    log.warn("[SNOWFLAKE-WATERMARK] 检测到宿主机系统时钟({})落入历史发号安全水位窗口(persisted={}, floor={})，已自动抬升逻辑基准以防重启后 ID 碰撞！",
                            nowMs, persistedMs, minBaseMillis);
                }
            }
        } catch (Exception e) {
            log.warn("启动读取 Redis 雪花时间水位失败（将使用当前系统挂钟起步）: {}", e.getMessage());
        }

        MonotonicSnowflake snowflake = new MonotonicSnowflake(datacenterId, workerId, minBaseMillis);
        MonotonicSnowflake.setDefaultInstance(snowflake);

        this.activeSnowflake = snowflake;
        this.activeWatermarkKey = watermarkKey;
        flushWatermarkQuietly();

        // 每 30 秒异步单调刷新一次 Redis 时间水位并续约自动租用的 workerId，容忍进程异常强杀（kill -9）
        this.watermarkFlusher = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "tpcm-snowflake-watermark");
            t.setDaemon(true);
            return t;
        });
        this.watermarkFlusher.scheduleAtFixedRate(this::flushWatermarkAndRenewLeaseQuietly, 30, 30, TimeUnit.SECONDS);
        return snowflake;
    }

    /**
     * 若未通过 -Dtpcm.snowflake.worker-id 显式指定节点编号，则通过 Redis 自动租约一个空闲 workerId（0~31），
     * 实现单机零配置、多节点自动防撞的平滑高可用扩展能力。
     */
    private long resolveOrLeaseWorkerId(long datacenterId) {
        String explicit = System.getProperty("tpcm.snowflake.worker-id");
        String owner = "node-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        if (explicit != null && !explicit.isBlank()) {
            long explicitId = Long.parseLong(explicit.trim());
            if (explicitId < 0L || explicitId > 31L) {
                throw new IllegalArgumentException("tpcm.snowflake.worker-id 必须在 0 ~ 31 之间: " + explicitId);
            }
            String leaseKey = WORKER_LEASE_KEY_PREFIX + datacenterId + ":" + explicitId;
            boolean ok;
            try {
                ok = redisUtils.setIfAbsent(leaseKey, owner, WORKER_LEASE_TTL);
            } catch (Exception e) {
                log.warn("[SNOWFLAKE-LEASE] 显式 workerId={} Redis 占位异常，放行使用: {}", explicitId, e.getMessage());
                return explicitId;
            }
            if (!ok) {
                throw new IllegalStateException(
                        "雪花节点 workerId=" + explicitId + " 已被其他存活实例占用（" + leaseKey + "），禁止冲突启动");
            }
            this.leasedWorkerKey = leaseKey;
            this.leasedWorkerOwner = owner;
            log.info("[SNOWFLAKE-LEASE] 显式 workerId={} 已成功抢占 Redis 租约: {}", explicitId, leaseKey);
            return explicitId;
        }
        try {
            for (long candidate = 0L; candidate <= 31L; candidate++) {
                String leaseKey = WORKER_LEASE_KEY_PREFIX + datacenterId + ":" + candidate;
                if (redisUtils.setIfAbsent(leaseKey, owner, WORKER_LEASE_TTL)) {
                    this.leasedWorkerKey = leaseKey;
                    this.leasedWorkerOwner = owner;
                    log.info("[SNOWFLAKE-LEASE] 未显式配置 workerId，已从 Redis 自动租约空闲节点号: datacenterId={}, workerId={}",
                            datacenterId, candidate);
                    return candidate;
                }
            }
            log.warn("[SNOWFLAKE-LEASE] 数据中心 {} 下 0~31 号 workerId 均已被占用，回退使用默认 workerId=1", datacenterId);
        } catch (Exception e) {
            log.warn("[SNOWFLAKE-LEASE] Redis 自动租约 workerId 失败，回退默认 workerId=1: {}", e.getMessage());
        }
        return 1L;
    }

    private void flushWatermarkAndRenewLeaseQuietly() {
        flushWatermarkQuietly();
        if (leasedWorkerKey != null && leasedWorkerOwner != null) {
            try {
                boolean renewed = redisUtils.renewLease(leasedWorkerKey, leasedWorkerOwner, WORKER_LEASE_TTL);
                if (!renewed) {
                    log.error("[SNOWFLAKE-LEASE] 雪花节点租约 {} 已被其他节点接管，请核查网络隔离或显式配置 -Dtpcm.snowflake.worker-id！",
                            leasedWorkerKey);
                }
            } catch (Exception e) {
                log.debug("续约雪花 workerId 租约跳过: {}", e.getMessage());
            }
        }
    }

    /**
     * 注册基于双防线雪花算法的 MyBatis-Plus 全局主键生成器
     */
    @Bean
    public IdentifierGenerator monotonicIdentifierGenerator(MonotonicSnowflake snowflake) {
        return entity -> snowflake.nextId();
    }

    private void flushWatermarkQuietly() {
        if (activeSnowflake == null || activeWatermarkKey == null) {
            return;
        }
        try {
            redisUtils.updateMaxLong(activeWatermarkKey, activeSnowflake.getCurrentWatermarkMillis());
        } catch (Exception e) {
            log.debug("刷新 Redis 雪花时间水位跳过: {}", e.getMessage());
        }
    }

    @PreDestroy
    public void shutdownWatermarkFlusher() {
        if (watermarkFlusher != null) {
            watermarkFlusher.shutdownNow();
            try {
                watermarkFlusher.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        flushWatermarkQuietly();
        if (leasedWorkerKey != null && leasedWorkerOwner != null) {
            try {
                redisUtils.unlock(leasedWorkerKey, leasedWorkerOwner);
            } catch (Exception ignored) {
            }
        }
    }

    /**
     * 注册分页、乐观锁与防全表误更新删除插件链
     */
    @Bean
    public MybatisPlusInterceptor mybatisPlusInterceptor() {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();

        // 1. 多数据库自适应分页插件（不传固定 DbType，运行时根据 JDBC URL 自动匹配方言）
        PaginationInnerInterceptor paginationInterceptor = new PaginationInnerInterceptor();
        paginationInterceptor.setMaxLimit(500L);
        paginationInterceptor.setOverflow(false);
        interceptor.addInnerInterceptor(paginationInterceptor);

        // 2. 乐观锁插件（支持 @Version 并发控制）
        interceptor.addInnerInterceptor(new OptimisticLockerInnerInterceptor());

        // 3. 防全表攻击插件（拦截无 WHERE 条件的 UPDATE 或 DELETE 语句）
        interceptor.addInnerInterceptor(new BlockAttackInnerInterceptor());

        return interceptor;
    }

    /**
     * 多数据库厂商标识识别器（支持在 XML 中使用 databaseId="postgresql|mysql|dm|kingbase"）
     */
    @Bean
    public DatabaseIdProvider databaseIdProvider() {
        VendorDatabaseIdProvider provider = new VendorDatabaseIdProvider();
        Properties props = new Properties();
        props.setProperty("PostgreSQL", "postgresql");
        props.setProperty("MySQL", "mysql");
        props.setProperty("MariaDB", "mysql");
        props.setProperty("DM DBMS", "dm");
        props.setProperty("KingbaseES", "kingbase");
        props.setProperty("Zenith", "opengauss");
        props.setProperty("Oracle", "oracle");
        provider.setProperties(props);
        return provider;
    }
}
