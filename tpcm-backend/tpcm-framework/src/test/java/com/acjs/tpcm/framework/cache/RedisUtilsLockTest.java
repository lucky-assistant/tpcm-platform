package com.acjs.tpcm.framework.cache;

import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.common.exception.BizException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.data.redis.core.script.RedisScript;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * {@link RedisUtils} 分布式锁模板方法单元测试（基于 Mockito，零外部 Redis 依赖）
 */
@ExtendWith(MockitoExtension.class)
class RedisUtilsLockTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private RedisUtils redisUtils;

    @BeforeEach
    void setUp() {
        when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        redisUtils = new RedisUtils(redisTemplate);
    }

    @Test
    void shouldAcquireExecuteAndAlwaysUnlock() {
        when(valueOperations.setIfAbsent(eq("tpcm:lock:order:1"), anyString(), eq(Duration.ofSeconds(10))))
                .thenReturn(true);
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("tpcm:lock:order:1")), anyString()))
                .thenReturn(1L);

        String result = redisUtils.executeWithLock("tpcm:lock:order:1", Duration.ofSeconds(10), () -> "DONE");
        assertEquals("DONE", result);
        verify(redisTemplate, times(1)).execute(any(RedisScript.class), eq(List.of("tpcm:lock:order:1")), anyString());
    }

    @Test
    void shouldReleaseLockEvenWhenActionThrows() {
        when(valueOperations.setIfAbsent(eq("tpcm:lock:order:2"), anyString(), eq(Duration.ofSeconds(5))))
                .thenReturn(true);
        when(redisTemplate.execute(any(RedisScript.class), eq(List.of("tpcm:lock:order:2")), anyString()))
                .thenReturn(1L);

        assertThrows(IllegalStateException.class, () ->
                redisUtils.executeWithLock("tpcm:lock:order:2", Duration.ofSeconds(5), () -> {
                    throw new IllegalStateException("业务异常");
                }));

        // 即使业务抛异常，锁也必须被原子释放
        verify(redisTemplate, times(1)).execute(any(RedisScript.class), eq(List.of("tpcm:lock:order:2")), anyString());
    }

    @Test
    void shouldFailFastWithoutUnlockingWhenLockContended() {
        when(valueOperations.setIfAbsent(eq("tpcm:lock:order:3"), anyString(), eq(Duration.ofSeconds(5))))
                .thenReturn(false);

        BizException ex = assertThrows(BizException.class, () ->
                redisUtils.executeWithLock("tpcm:lock:order:3", Duration.ofSeconds(5), "锁被占用", () -> "NEVER"));
        assertEquals(ResultCode.TOO_MANY_REQUESTS.getCode(), ex.getCode());
        assertEquals("锁被占用", ex.getMessage());

        // 未抢到锁绝不能调用 unlock
        verify(redisTemplate, never()).execute(any(RedisScript.class), anyList(), any());

        AtomicBoolean ran = new AtomicBoolean(false);
        assertFalse(redisUtils.tryExecuteWithLock("tpcm:lock:order:3", Duration.ofSeconds(5), () -> ran.set(true)));
        assertFalse(ran.get());
    }

    @Test
    void shouldGuardNullKeysAndNonPositiveTtlSafely() {
        RedisUtils guarded = new RedisUtils(redisTemplate);
        reset(redisTemplate, valueOperations);

        guarded.setString(null, "v");
        guarded.setString("k", null);
        assertFalse(guarded.setIfAbsent("k", "v", Duration.ZERO));
        assertFalse(guarded.setIfAbsent("k", "v", Duration.ofSeconds(-1)));
        assertEquals(-2L, guarded.getExpireSeconds(null));
        assertFalse(guarded.unlock(null, "owner"));
        assertFalse(guarded.unlock("k", null));
        assertFalse(guarded.renewLease("k", "owner", Duration.ZERO));
        assertEquals(0L, guarded.hDelete("k"));
        assertEquals(0L, guarded.sAdd("k", (Object) null));
        assertEquals(0L, guarded.zRemove("k", (Object) null));

        verifyNoInteractions(redisTemplate);
    }
}
