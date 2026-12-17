package com.acjs.tpcm.framework.web.aspect;

import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.web.annotation.Idempotent;
import com.acjs.tpcm.framework.web.annotation.RepeatSubmit;
import org.aspectj.lang.ProceedingJoinPoint;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * {@link IdempotentAspect} 与 {@link RepeatSubmitAspect} 异常回滚安全测试
 * （验证 Redis 解锁抛异常时不得掩盖原始业务异常）
 */
@ExtendWith(MockitoExtension.class)
class WebAspectExceptionSafetyTest {

    @Mock
    private RedisUtils redisUtils;
    @Mock
    private ProceedingJoinPoint joinPoint;

    @AfterEach
    void tearDown() {
        RequestContextHolder.resetRequestAttributes();
    }

    @Test
    void shouldPreserveOriginalBusinessExceptionWhenUnlockFailsInIdempotentAspect() throws Throwable {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/biz/orders");
        req.addHeader(IdempotentAspect.HEADER_IDEMPOTENT_BIZ_KEY, "ORD-2026-001");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));

        when(redisUtils.setIfAbsent(startsWith("tpcm:idemp:biz:"), anyString(), any(Duration.class))).thenReturn(true);
        when(joinPoint.proceed()).thenThrow(new BizException("库存不足"));
        when(redisUtils.unlock(anyString(), anyString())).thenThrow(new RuntimeException("Redis 连接断开"));

        Idempotent ann = mock(Idempotent.class);
        when(ann.mode()).thenReturn(Idempotent.Mode.BIZ_KEY);
        when(ann.ttlMinutes()).thenReturn(60);

        IdempotentAspect aspect = new IdempotentAspect(redisUtils);
        BizException thrown = assertThrows(BizException.class, () -> aspect.verifyIdempotent(joinPoint, ann));
        assertEquals("库存不足", thrown.getMessage());
        verify(redisUtils).unlock(startsWith("tpcm:idemp:biz:"), anyString());
    }

    @Test
    void shouldPreserveOriginalBusinessExceptionWhenUnlockFailsInRepeatSubmitAspect() throws Throwable {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/system/users");
        RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req));

        when(joinPoint.getArgs()).thenReturn(new Object[]{"payload"});
        when(redisUtils.setIfAbsent(startsWith("tpcm:repeat:"), anyString(), any(Duration.class))).thenReturn(true);
        when(joinPoint.proceed()).thenThrow(new BizException("账号已存在"));
        when(redisUtils.unlock(anyString(), anyString())).thenThrow(new RuntimeException("Redis timeout"));

        RepeatSubmit ann = mock(RepeatSubmit.class);
        when(ann.intervalMs()).thenReturn(3000L);

        RepeatSubmitAspect aspect = new RepeatSubmitAspect(redisUtils);
        BizException thrown = assertThrows(BizException.class, () -> aspect.checkRepeat(joinPoint, ann));
        assertEquals("账号已存在", thrown.getMessage());
        verify(redisUtils).unlock(startsWith("tpcm:repeat:"), anyString());
    }
}
