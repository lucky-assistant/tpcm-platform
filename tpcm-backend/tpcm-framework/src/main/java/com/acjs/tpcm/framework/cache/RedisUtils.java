package com.acjs.tpcm.framework.cache;

import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.IdUtils;
import com.acjs.tpcm.common.utils.JsonUtils;
import org.springframework.data.redis.core.Cursor;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * 完备的企业级 Redis 统一操作工具类（全站唯一缓存与分布式状态底座）
 * <p>
 * 特性覆盖：
 * 1. 统一基于 {@link StringRedisTemplate} + {@link JsonUtils}，彻底告别 JDK 二进制序列化乱码，Redis 客户端直接可读；
 * 2. 全量覆盖 String / Object、批量 mGet / mSet、Hash、List、Set、ZSet、Key/TTL、Pub/Sub 发布、原子时间窗计数器、单调最大值水位及 Lua 安全分布式锁；
 * 3. 前缀扫描采用非阻塞 {@code SCAN} 游标代替阻塞式 {@code KEYS *}，防止大库阻塞主线程。
 * </p>
 */
@Component
public class RedisUtils {

    /**
     * 原子窗口计数 Lua 脚本：首次自增自动绑定过期时间，避免 INCR 与 EXPIRE 非原子导致永久不过期
     */
    private static final DefaultRedisScript<Long> INCR_WITH_EXPIRE_SCRIPT = new DefaultRedisScript<>(
            "local current = redis.call('INCR', KEYS[1]); " +
            "if current == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]); end; " +
            "return current;",
            Long.class
    );

    /**
     * 原子释放分布式锁 Lua 脚本：仅当锁持有者标识匹配时才删除，防止误删其他线程的锁
     */
    private static final DefaultRedisScript<Long> UNLOCK_SCRIPT = new DefaultRedisScript<>(
            "if redis.call('GET', KEYS[1]) == ARGV[1] then return redis.call('DEL', KEYS[1]); else return 0; end;",
            Long.class
    );

    /**
     * 原子续约分布式锁/租约 Lua 脚本：仅当持有者匹配时延长 TTL，若键已过期缺失则原子抢回，避免覆盖其他节点租约
     */
    private static final DefaultRedisScript<Long> RENEW_LEASE_SCRIPT = new DefaultRedisScript<>(
            "local cur = redis.call('GET', KEYS[1]); " +
            "if cur == ARGV[1] then redis.call('PEXPIRE', KEYS[1], ARGV[2]); return 1; " +
            "elseif not cur then redis.call('SET', KEYS[1], ARGV[1], 'PX', ARGV[2]); return 1; " +
            "else return 0; end;",
            Long.class
    );

    /**
     * 原子单调最大值更新 Lua 脚本：仅当新值大于旧值时覆盖写入（用于雪花 ID 时间水位防回拨）
     */
    private static final DefaultRedisScript<Long> UPDATE_MAX_LONG_SCRIPT = new DefaultRedisScript<>(
            "local cur = tonumber(redis.call('GET', KEYS[1])) or 0; " +
            "local val = tonumber(ARGV[1]); " +
            "if val > cur then redis.call('SET', KEYS[1], ARGV[1]); return val; else return cur; end;",
            Long.class
    );

    /**
     * 原子条件更新脚本：仅当 Key 存在且剩余有效期大于阈值毫秒数（或为永不过期 -1）时覆盖新值并保留原剩余 TTL，
     * 避免并发场景下“先读 TTL 再写值”把刚注销或已踢出的会话重新复活。
     */
    private static final DefaultRedisScript<Long> SET_IF_PRESENT_KEEP_TTL_SCRIPT = new DefaultRedisScript<>(
            "local ttl = redis.call('pttl', KEYS[1]) " +
                    "if ttl == -2 then return 0 end " +
                    "local minMs = tonumber(ARGV[2]) " +
                    "if ttl >= 0 and ttl <= minMs then return 0 end " +
                    "if ttl > 0 then redis.call('set', KEYS[1], ARGV[1], 'PX', ttl) " +
                    "else redis.call('set', KEYS[1], ARGV[1]) end " +
                    "return 1",
            Long.class
    );

    private final StringRedisTemplate redisTemplate;

    public RedisUtils(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    public StringRedisTemplate getRedisTemplate() {
        return redisTemplate;
    }

    // ========================================================================
    // 一、 String / Object 基础操作与批量读写
    // ========================================================================

    public void set(String key, Object value) {
        set(key, value, null);
    }

    public void set(String key, Object value, Duration ttl) {
        if (key == null || value == null) {
            return;
        }
        String str = serialize(value);
        if (ttl == null) {
            redisTemplate.opsForValue().set(key, str);
        } else if (ttl.isZero() || ttl.isNegative()) {
            delete(key);
        } else {
            redisTemplate.opsForValue().set(key, str, ttl);
        }
    }

    public void setString(String key, String value) {
        if (key == null || value == null) {
            return;
        }
        redisTemplate.opsForValue().set(key, value);
    }

    public void setString(String key, String value, Duration ttl) {
        if (key == null || value == null) {
            return;
        }
        if (ttl == null) {
            redisTemplate.opsForValue().set(key, value);
        } else if (ttl.isZero() || ttl.isNegative()) {
            delete(key);
        } else {
            redisTemplate.opsForValue().set(key, value, ttl);
        }
    }

    public boolean setIfAbsent(String key, Object value, Duration ttl) {
        if (key == null || value == null) {
            return false;
        }
        if (ttl != null && (ttl.isZero() || ttl.isNegative())) {
            return false;
        }
        Boolean ok = (ttl == null)
                ? redisTemplate.opsForValue().setIfAbsent(key, serialize(value))
                : redisTemplate.opsForValue().setIfAbsent(key, serialize(value), ttl);
        return Boolean.TRUE.equals(ok);
    }

    /**
     * 仅当 Key 存在且剩余有效期大于 {@code minRemainSeconds} 秒时原子覆盖其值并保留原剩余 TTL。
     *
     * @param key              Redis 键
     * @param value            待写入的新值
     * @param minRemainSeconds 允许更新的最小剩余秒数阈值（传 0 表示只要未过期即可更新）
     * @return {@code true} 表示原子更新成功；{@code false} 表示 Key 不存在或已低于最小剩余有效期
     */
    public boolean setIfPresentKeepTtl(String key, Object value, long minRemainSeconds) {
        if (key == null || value == null) {
            return false;
        }
        String serialized = serialize(value);
        long minMs = Math.max(0L, minRemainSeconds) * 1000L;
        Long result = redisTemplate.execute(
                SET_IF_PRESENT_KEEP_TTL_SCRIPT,
                List.of(key),
                serialized,
                String.valueOf(minMs));
        return Long.valueOf(1L).equals(result);
    }

    public String getString(String key) {
        return key == null ? null : redisTemplate.opsForValue().get(key);
    }

    public <T> T get(String key, Class<T> clazz) {
        String val = getString(key);
        if (val == null) {
            return null;
        }
        if (clazz == String.class) {
            return clazz.cast(val);
        }
        return JsonUtils.parseObject(val, clazz);
    }

    /**
     * 原子读取并立即删除（一次性消费即焚，用于验证码、一次性幂等凭证）
     */
    public String getAndDelete(String key) {
        return key == null ? null : redisTemplate.opsForValue().getAndDelete(key);
    }

    public List<String> multiGet(Collection<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return Collections.emptyList();
        }
        List<String> res = redisTemplate.opsForValue().multiGet(keys);
        return res == null ? Collections.emptyList() : res;
    }

    public void multiSet(Map<String, Object> keyValues) {
        if (keyValues == null || keyValues.isEmpty()) {
            return;
        }
        Map<String, String> serialized = new LinkedHashMap<>(keyValues.size());
        keyValues.forEach((k, v) -> {
            if (k != null && v != null) {
                serialized.put(k, serialize(v));
            }
        });
        if (!serialized.isEmpty()) {
            redisTemplate.opsForValue().multiSet(serialized);
        }
    }

    // ========================================================================
    // 二、 Key 管理、TTL 与非阻塞 SCAN 前缀操作
    // ========================================================================

    public boolean hasKey(String key) {
        return key != null && Boolean.TRUE.equals(redisTemplate.hasKey(key));
    }

    public boolean expire(String key, Duration ttl) {
        if (key == null || ttl == null) {
            return false;
        }
        if (ttl.isZero() || ttl.isNegative()) {
            return delete(key);
        }
        return Boolean.TRUE.equals(redisTemplate.expire(key, ttl));
    }

    /**
     * 获取 Key 剩余有效秒数（-1 永不过期，-2 不存在）
     */
    public long getExpireSeconds(String key) {
        if (key == null) {
            return -2L;
        }
        Long sec = redisTemplate.getExpire(key, TimeUnit.SECONDS);
        return sec == null ? -2L : sec;
    }

    public boolean delete(String key) {
        return key != null && Boolean.TRUE.equals(redisTemplate.delete(key));
    }

    public long delete(Collection<String> keys) {
        if (keys == null || keys.isEmpty()) {
            return 0L;
        }
        Long count = redisTemplate.delete(keys);
        return count == null ? 0L : count;
    }

    /**
     * 使用非阻塞 SCAN 游标查找指定前缀的所有 Key（严禁生产使用阻塞式 KEYS 命令）
     */
    public Set<String> scanKeysByPrefix(String prefix) {
        if (prefix == null) {
            return Collections.emptySet();
        }
        Set<String> keys = new HashSet<>();
        ScanOptions options = ScanOptions.scanOptions().match(prefix + "*").count(200).build();
        try (Cursor<String> cursor = redisTemplate.scan(options)) {
            while (cursor.hasNext()) {
                keys.add(cursor.next());
            }
        }
        return keys;
    }

    public long deleteByPrefix(String prefix) {
        Set<String> keys = scanKeysByPrefix(prefix);
        return delete(keys);
    }

    // ========================================================================
    // 三、 原子计数、单调水位与 Lua 分布式锁
    // ========================================================================

    /**
     * 原子时间窗口自增（首次创建自动绑定窗口过期时间，用于限流与密码错误计数）
     */
    public long incrementWithWindow(String key, Duration windowTtl) {
        Objects.requireNonNull(key, "key 不能为 null");
        long ttlMs = (windowTtl == null || windowTtl.isZero() || windowTtl.isNegative())
                ? 1000L
                : windowTtl.toMillis();
        Long val = redisTemplate.execute(
                INCR_WITH_EXPIRE_SCRIPT,
                Collections.singletonList(key),
                String.valueOf(ttlMs));
        return val == null ? 1L : val;
    }

    public long increment(String key, long delta) {
        if (key == null) {
            return 0L;
        }
        Long val = redisTemplate.opsForValue().increment(key, delta);
        return val == null ? 0L : val;
    }

    /**
     * 原子更新单调最大长整型值（仅当 newValue > 当前存储值时写入，返回最终最大值）
     */
    public long updateMaxLong(String key, long newValue) {
        Objects.requireNonNull(key, "key 不能为 null");
        Long res = redisTemplate.execute(
                UPDATE_MAX_LONG_SCRIPT,
                Collections.singletonList(key),
                String.valueOf(newValue));
        return res == null ? newValue : res;
    }

    public boolean tryLock(String lockKey, String ownerToken, Duration leaseTime) {
        return setIfAbsent(lockKey, ownerToken, leaseTime);
    }

    public boolean unlock(String lockKey, String ownerToken) {
        if (lockKey == null || ownerToken == null) {
            return false;
        }
        Long res = redisTemplate.execute(UNLOCK_SCRIPT, List.of(lockKey), ownerToken);
        return res != null && res > 0;
    }

    /**
     * 原子续约租约或分布式锁（仅当当前持有者仍为 {@code ownerToken} 或键已自然消失时续期，不覆写其他节点租约）
     */
    public boolean renewLease(String lockKey, String ownerToken, Duration leaseTime) {
        if (lockKey == null || ownerToken == null || leaseTime == null || leaseTime.isZero() || leaseTime.isNegative()) {
            return false;
        }
        Long res = redisTemplate.execute(
                RENEW_LEASE_SCRIPT,
                List.of(lockKey),
                ownerToken,
                String.valueOf(leaseTime.toMillis()));
        return res != null && res > 0;
    }

    /**
     * 分布式锁安全执行模板（带返回值）：自动生成唯一持有者标识并在 {@code finally} 中原子释放锁，
     * 抢锁失败时抛出 {@link BizException}，避免业务代码漏写释放逻辑或误删他人锁。
     *
     * @param lockKey   分布式锁 Key（建议遵循 {@code tpcm:lock:业务模块:唯一标识} 规范）
     * @param leaseTime 锁自动过期兜底租约时长
     * @param action    持锁期间执行的业务逻辑
     * @param <T>       返回值类型
     * @return 业务逻辑执行结果
     */
    public <T> T executeWithLock(String lockKey, Duration leaseTime, Supplier<T> action) {
        return executeWithLock(lockKey, leaseTime, "操作正在处理中，请稍后重试", action);
    }

    /**
     * 分布式锁安全执行模板（带返回值与自定义抢锁失败提示文案）
     */
    public <T> T executeWithLock(String lockKey, Duration leaseTime, String lockFailMessage, Supplier<T> action) {
        Objects.requireNonNull(action, "持锁执行回调 action 不能为空");
        String ownerToken = IdUtils.simpleUuid();
        if (!tryLock(lockKey, ownerToken, leaseTime)) {
            throw new BizException(ResultCode.TOO_MANY_REQUESTS,
                    lockFailMessage == null || lockFailMessage.isBlank() ? "操作正在处理中，请稍后重试" : lockFailMessage);
        }
        try {
            return action.get();
        } finally {
            unlock(lockKey, ownerToken);
        }
    }

    /**
     * 分布式锁安全执行模板（无返回值版本，抢锁失败抛出 {@link BizException}）
     */
    public void executeWithLock(String lockKey, Duration leaseTime, Runnable action) {
        Objects.requireNonNull(action, "持锁执行回调 action 不能为空");
        executeWithLock(lockKey, leaseTime, () -> {
            action.run();
            return null;
        });
    }

    /**
     * 非阻塞尝试持锁执行模板：抢锁成功执行并返回 {@code true}，未抢到直接返回 {@code false} 不抛异常
     * （特别适合集群定时任务防多节点重复执行）。
     */
    public boolean tryExecuteWithLock(String lockKey, Duration leaseTime, Runnable action) {
        Objects.requireNonNull(action, "持锁执行回调 action 不能为空");
        String ownerToken = IdUtils.simpleUuid();
        if (!tryLock(lockKey, ownerToken, leaseTime)) {
            return false;
        }
        try {
            action.run();
            return true;
        } finally {
            unlock(lockKey, ownerToken);
        }
    }

    // ========================================================================
    // 四、 Hash 操作
    // ========================================================================

    public void hPut(String key, String hashKey, Object value) {
        if (key == null || hashKey == null || value == null) {
            return;
        }
        redisTemplate.opsForHash().put(key, hashKey, serialize(value));
    }

    public void hPutAll(String key, Map<String, Object> entries) {
        if (key == null || entries == null || entries.isEmpty()) {
            return;
        }
        Map<String, String> serialized = new LinkedHashMap<>(entries.size());
        entries.forEach((k, v) -> {
            if (k != null && v != null) {
                serialized.put(k, serialize(v));
            }
        });
        if (!serialized.isEmpty()) {
            redisTemplate.opsForHash().putAll(key, serialized);
        }
    }

    public String hGet(String key, String hashKey) {
        if (key == null || hashKey == null) {
            return null;
        }
        Object val = redisTemplate.opsForHash().get(key, hashKey);
        return val == null ? null : val.toString();
    }

    public <T> T hGetObject(String key, String hashKey, Class<T> clazz) {
        String raw = hGet(key, hashKey);
        if (raw == null) {
            return null;
        }
        return clazz == String.class ? clazz.cast(raw) : JsonUtils.parseObject(raw, clazz);
    }

    public Map<Object, Object> hGetAll(String key) {
        if (key == null) {
            return Collections.emptyMap();
        }
        return redisTemplate.opsForHash().entries(key);
    }

    public boolean hHasKey(String key, String hashKey) {
        if (key == null || hashKey == null) {
            return false;
        }
        return Boolean.TRUE.equals(redisTemplate.opsForHash().hasKey(key, hashKey));
    }

    public long hDelete(String key, Object... hashKeys) {
        if (key == null || hashKeys == null || hashKeys.length == 0) {
            return 0L;
        }
        Object[] nonNullKeys = java.util.Arrays.stream(hashKeys).filter(Objects::nonNull).toArray();
        if (nonNullKeys.length == 0) {
            return 0L;
        }
        Long count = redisTemplate.opsForHash().delete(key, nonNullKeys);
        return count == null ? 0L : count;
    }

    public long hIncrement(String key, String hashKey, long delta) {
        Objects.requireNonNull(key, "key 不能为 null");
        Objects.requireNonNull(hashKey, "hashKey 不能为 null");
        return redisTemplate.opsForHash().increment(key, hashKey, delta);
    }

    // ========================================================================
    // 五、 List 操作
    // ========================================================================

    public long lPush(String key, Object value) {
        if (key == null || value == null) {
            return 0L;
        }
        Long len = redisTemplate.opsForList().leftPush(key, serialize(value));
        return len == null ? 0L : len;
    }

    public long rPush(String key, Object value) {
        if (key == null || value == null) {
            return 0L;
        }
        Long len = redisTemplate.opsForList().rightPush(key, serialize(value));
        return len == null ? 0L : len;
    }

    public String lPop(String key) {
        return key == null ? null : redisTemplate.opsForList().leftPop(key);
    }

    public String rPop(String key) {
        return key == null ? null : redisTemplate.opsForList().rightPop(key);
    }

    public List<String> lRange(String key, long start, long end) {
        if (key == null) {
            return Collections.emptyList();
        }
        List<String> list = redisTemplate.opsForList().range(key, start, end);
        return list == null ? Collections.emptyList() : list;
    }

    public long lSize(String key) {
        if (key == null) {
            return 0L;
        }
        Long size = redisTemplate.opsForList().size(key);
        return size == null ? 0L : size;
    }

    // ========================================================================
    // 六、 Set 操作
    // ========================================================================

    public long sAdd(String key, Object... values) {
        if (key == null || values == null || values.length == 0) {
            return 0L;
        }
        String[] serialized = serializeNonNullStrings(values);
        if (serialized.length == 0) {
            return 0L;
        }
        Long count = redisTemplate.opsForSet().add(key, serialized);
        return count == null ? 0L : count;
    }

    public long sRemove(String key, Object... values) {
        if (key == null || values == null || values.length == 0) {
            return 0L;
        }
        Object[] serialized = serializeNonNullStrings(values);
        if (serialized.length == 0) {
            return 0L;
        }
        Long count = redisTemplate.opsForSet().remove(key, serialized);
        return count == null ? 0L : count;
    }

    public Set<String> sMembers(String key) {
        if (key == null) {
            return Collections.emptySet();
        }
        Set<String> members = redisTemplate.opsForSet().members(key);
        return members == null ? Collections.emptySet() : members;
    }

    public boolean sIsMember(String key, Object value) {
        if (key == null || value == null) {
            return false;
        }
        return Boolean.TRUE.equals(redisTemplate.opsForSet().isMember(key, serialize(value)));
    }

    public long sSize(String key) {
        if (key == null) {
            return 0L;
        }
        Long size = redisTemplate.opsForSet().size(key);
        return size == null ? 0L : size;
    }

    // ========================================================================
    // 七、 ZSet 有序集合操作
    // ========================================================================

    public boolean zAdd(String key, Object value, double score) {
        if (key == null || value == null) {
            return false;
        }
        return Boolean.TRUE.equals(redisTemplate.opsForZSet().add(key, serialize(value), score));
    }

    public Double zIncrementScore(String key, Object value, double delta) {
        if (key == null || value == null) {
            return null;
        }
        return redisTemplate.opsForZSet().incrementScore(key, serialize(value), delta);
    }

    public Set<String> zRange(String key, long start, long end) {
        if (key == null) {
            return Collections.emptySet();
        }
        Set<String> res = redisTemplate.opsForZSet().range(key, start, end);
        return res == null ? Collections.emptySet() : res;
    }

    public Set<String> zReverseRange(String key, long start, long end) {
        if (key == null) {
            return Collections.emptySet();
        }
        Set<String> res = redisTemplate.opsForZSet().reverseRange(key, start, end);
        return res == null ? Collections.emptySet() : res;
    }

    public Set<ZSetOperations.TypedTuple<String>> zReverseRangeWithScores(String key, long start, long end) {
        if (key == null) {
            return Collections.emptySet();
        }
        Set<ZSetOperations.TypedTuple<String>> res = redisTemplate.opsForZSet().reverseRangeWithScores(key, start, end);
        return res == null ? Collections.emptySet() : res;
    }

    public Double zScore(String key, Object value) {
        if (key == null || value == null) {
            return null;
        }
        return redisTemplate.opsForZSet().score(key, serialize(value));
    }

    public long zRemove(String key, Object... values) {
        if (key == null || values == null || values.length == 0) {
            return 0L;
        }
        Object[] serialized = serializeNonNullStrings(values);
        if (serialized.length == 0) {
            return 0L;
        }
        Long count = redisTemplate.opsForZSet().remove(key, serialized);
        return count == null ? 0L : count;
    }

    public long zSize(String key) {
        if (key == null) {
            return 0L;
        }
        Long size = redisTemplate.opsForZSet().size(key);
        return size == null ? 0L : size;
    }

    // ========================================================================
    // 八、 Pub/Sub 消息发布（用于跨节点 SSE 广播等集群通信）
    // ========================================================================

    public void publish(String channel, Object message) {
        if (channel == null || message == null) {
            return;
        }
        redisTemplate.convertAndSend(channel, serialize(message));
    }

    private String[] serializeNonNullStrings(Object[] values) {
        return java.util.Arrays.stream(values)
                .filter(Objects::nonNull)
                .map(this::serialize)
                .toArray(String[]::new);
    }

    private String serialize(Object value) {
        return (value instanceof String s) ? s : JsonUtils.toJson(value);
    }
}
