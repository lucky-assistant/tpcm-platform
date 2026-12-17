package com.acjs.tpcm.framework.web.aspect;
import com.acjs.tpcm.framework.web.annotation.RateLimit;

import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.common.utils.IpUtils;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.security.manager.SecurityContextUtils;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.JoinPoint;
import org.aspectj.lang.annotation.Aspect;
import org.aspectj.lang.annotation.Before;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;

/**
 * {@link RateLimit} 接口限流 AOP 切面（底层委托 {@link RedisUtils#incrementWithWindow} 实现原子时间窗口计数）
 */
@Aspect
@Component
public class RateLimitAspect {

    private static final String RATE_KEY_PREFIX = "tpcm:ratelimit:";

    private final RedisUtils redisUtils;

    public RateLimitAspect(RedisUtils redisUtils) {
        this.redisUtils = redisUtils;
    }

    @Before("@annotation(rateLimit)")
    public void checkRateLimit(JoinPoint joinPoint, RateLimit rateLimit) {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            return;
        }
        HttpServletRequest request = attrs.getRequest();
        String methodSig = joinPoint.getSignature().getDeclaringTypeName() + "." + joinPoint.getSignature().getName();

        String dimension = switch (rateLimit.limitType()) {
            case IP -> IpUtils.extractClientIp(request::getHeader, request.getRemoteAddr());
            case USER -> {
                Long uid = SecurityContextUtils.getCurrentUserId();
                yield uid != null ? String.valueOf(uid) : IpUtils.extractClientIp(request::getHeader, request.getRemoteAddr());
            }
            case GLOBAL -> "GLOBAL";
        };

        String cacheKey = RATE_KEY_PREFIX + methodSig + ":" + dimension;
        long count = redisUtils.incrementWithWindow(cacheKey, Duration.ofSeconds(Math.max(1, rateLimit.windowSeconds())));
        if (count > rateLimit.maxRequests()) {
            throw new BizException(ResultCode.TOO_MANY_REQUESTS, rateLimit.message());
        }
    }
}
