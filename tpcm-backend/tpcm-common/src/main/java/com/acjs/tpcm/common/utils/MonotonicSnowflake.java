package com.acjs.tpcm.common.utils;

/**
 * 抗时钟回拨增强版 64 位趋势递增雪花主键生成器（Monotonic Snowflake）
 * <p>
 * 双层时钟回拨免疫设计：
 * 1. 【运行期零回拨】：仅在实例初始化瞬间读取一次系统挂钟时间作为基准点，
 *    后续运行期完全依靠硬件单调时钟 {@link System#nanoTime()} 推进逻辑毫秒时间戳，
 *    运行期间无论宿主机时钟被 NTP 校时还是人为回拨，均 0 报错、0 重复；
 * 2. 【重启期水位兜底】：支持传入持久化历史最大时间戳水位 {@code minBaseWallMillis}（由框架层结合 Redis 单调水位维护），
 *    即使宿主机时间被大幅回拨后再重启 JVM，基准时间戳依然严格大于历史水位，数学上杜绝重启后 ID 碰撞。
 * </p>
 *
 * 64 位比特位分配：
 * [0: 符号位 1bit] [41bit 毫秒差值(可用约69年)] [5bit 数据中心ID] [5bit 机器节点ID] [12bit 毫秒内序列号(每毫秒4096个)]
 */
public class MonotonicSnowflake {

    /**
     * 起始纪元时间戳：2025-01-01 00:00:00 GMT+8 (1735660800000L)
     */
    private static final long EPOCH_MILLIS = 1735660800000L;

    private static final long WORKER_ID_BITS = 5L;
    private static final long DATACENTER_ID_BITS = 5L;
    private static final long MAX_WORKER_ID = ~(-1L << WORKER_ID_BITS);
    private static final long MAX_DATACENTER_ID = ~(-1L << DATACENTER_ID_BITS);
    private static final long SEQUENCE_BITS = 12L;

    private static final long WORKER_ID_SHIFT = SEQUENCE_BITS;
    private static final long DATACENTER_ID_SHIFT = SEQUENCE_BITS + WORKER_ID_BITS;
    private static final long TIMESTAMP_LEFT_SHIFT = SEQUENCE_BITS + WORKER_ID_BITS + DATACENTER_ID_BITS;
    private static final long SEQUENCE_MASK = ~(-1L << SEQUENCE_BITS);

    /**
     * 启动时锚定的挂钟毫秒与单调纳秒原点
     */
    private final long baseWallMillis;
    private final long baseNanoTime;

    private final long datacenterId;
    private final long workerId;

    private long sequence = 0L;
    private long lastTimestamp = -1L;

    /**
     * 全局默认实例（支持通过 JVM 系统属性初始化，并可在 Spring 启动时由带 Redis 水位兜底的实例替换）
     */
    private static volatile MonotonicSnowflake defaultInstance = new MonotonicSnowflake(
            Long.getLong("tpcm.snowflake.datacenter-id", 1L),
            Long.getLong("tpcm.snowflake.worker-id", 1L),
            0L);

    public MonotonicSnowflake(long datacenterId, long workerId) {
        this(datacenterId, workerId, 0L);
    }

    /**
     * @param datacenterId      数据中心 ID (0 ~ 31)
     * @param workerId          机器节点 ID (0 ~ 31)
     * @param minBaseWallMillis 历史持久化水位下限（若宿主机时间早于该水位，则从该水位起步防止重启碰撞）
     */
    public MonotonicSnowflake(long datacenterId, long workerId, long minBaseWallMillis) {
        if (datacenterId > MAX_DATACENTER_ID || datacenterId < 0) {
            throw new IllegalArgumentException("datacenterId 必须在 0 ~ " + MAX_DATACENTER_ID + " 之间");
        }
        if (workerId > MAX_WORKER_ID || workerId < 0) {
            throw new IllegalArgumentException("workerId 必须在 0 ~ " + MAX_WORKER_ID + " 之间");
        }
        this.datacenterId = datacenterId;
        this.workerId = workerId;
        long safeWall = Math.max(System.currentTimeMillis(), EPOCH_MILLIS + 1000L);
        this.baseWallMillis = Math.max(safeWall, minBaseWallMillis);
        this.baseNanoTime = System.nanoTime();
    }

    /**
     * 替换全局默认实例（供 Spring 容器装配带 Redis 水位保护的实例后调用）
     */
    public static void setDefaultInstance(MonotonicSnowflake instance) {
        if (instance != null) {
            defaultInstance = instance;
        }
    }

    public static MonotonicSnowflake getDefaultInstance() {
        return defaultInstance;
    }

    /**
     * 生成下一个全局唯一、严格趋势递增的 64 位整型主键 ID（线程安全）
     */
    public synchronized long nextId() {
        long timestamp = currentMonotonicMillis();

        if (timestamp < lastTimestamp) {
            timestamp = lastTimestamp;
        }

        if (lastTimestamp == timestamp) {
            sequence = (sequence + 1) & SEQUENCE_MASK;
            if (sequence == 0L) {
                timestamp = waitUntilNextMillis(lastTimestamp);
            }
        } else {
            sequence = 0L;
        }

        lastTimestamp = timestamp;

        return ((timestamp - EPOCH_MILLIS) << TIMESTAMP_LEFT_SHIFT)
                | (datacenterId << DATACENTER_ID_SHIFT)
                | (workerId << WORKER_ID_SHIFT)
                | sequence;
    }

    /**
     * 快捷静态方法：使用默认实例生成 ID
     */
    public static long generateId() {
        return defaultInstance.nextId();
    }

    /**
     * 从 64 位雪花 ID 反解出其对应的毫秒级纪元时间戳
     */
    public static long extractTimestampMillis(long snowflakeId) {
        return (snowflakeId >>> TIMESTAMP_LEFT_SHIFT) + EPOCH_MILLIS;
    }

    /**
     * 获取当前实例已推进到的最新逻辑毫秒时间戳（供外部定期持久化水位）
     */
    public synchronized long getCurrentWatermarkMillis() {
        return Math.max(lastTimestamp, currentMonotonicMillis());
    }

    public long getDatacenterId() {
        return datacenterId;
    }

    public long getWorkerId() {
        return workerId;
    }

    private long currentMonotonicMillis() {
        long elapsedMillis = (System.nanoTime() - baseNanoTime) / 1_000_000L;
        return baseWallMillis + Math.max(0L, elapsedMillis);
    }

    private long waitUntilNextMillis(long lastTs) {
        long ts = currentMonotonicMillis();
        while (ts <= lastTs) {
            Thread.onSpinWait();
            ts = currentMonotonicMillis();
        }
        return ts;
    }

    public static void main(String[] args) {
        System.out.println("=== 单调时钟防回拨雪花 ID 生成演示 ===");
        for (int i = 1; i <= 5; i++) {
            long id = MonotonicSnowflake.generateId();
            System.out.println("ID #" + i + " = " + id + " (位数: " + String.valueOf(id).length() + ")");
        }
    }
}
