package com.acjs.tpcm.framework.web.aspect;

import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.IdUtils;
import com.acjs.tpcm.common.utils.IpUtils;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.security.manager.OpenApiContextHolder;
import com.acjs.tpcm.framework.security.manager.SecurityContextUtils;
import com.acjs.tpcm.framework.web.annotation.Idempotent;
import jakarta.servlet.http.HttpServletRequest;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.Duration;
import java.util.UUID;

/**
 * 第二道防重防线：核心交易/第三方推送跨时间窗幂等控制切面
 * <p>
 * 按需标注在关键写接口上，支持两种幂等模式：
 * 1. {@code TOKEN} 模式（适合前端核心表单）：前端先调用 {@link #issueIdempotentToken()} 获取一次性幂等令牌放入请求头 {@code X-Idempotent-Token}，
 *    后端接口进入时通过 Redis 原子读取并删除（消费即焚），避免重复提交；
 * 2. {@code BIZ_KEY} 模式（适合第三方超时重试推送）：从请求头 {@code X-Idempotent-Key} 锁住外部唯一业务单号（默认锁 24 小时）。
 * </p>
 */
@Aspect
@Component
public class IdempotentAspect {

    private static final Logger log = LoggerFactory.getLogger(IdempotentAspect.class);

    public static final String HEADER_IDEMPOTENT_TOKEN = "X-Idempotent-Token";
    public static final String HEADER_IDEMPOTENT_BIZ_KEY = "X-Idempotent-Key";
    private static final String TOKEN_PREFIX = "tpcm:idemp:token:";
    private static final String BIZ_KEY_PREFIX = "tpcm:idemp:biz:";

    private final RedisUtils redisUtils;

    public IdempotentAspect(RedisUtils redisUtils) {
        this.redisUtils = redisUtils;
    }

    /**
     * 签发一张有效期 15 分钟的一次性幂等令牌
     */
    public String issueIdempotentToken() {
        String token = "idem_" + UUID.randomUUID().toString().replace("-", "");
        redisUtils.set(TOKEN_PREFIX + token, "1", Duration.ofMinutes(15));
        return token;
    }

    @Around("@annotation(idempotent)")
    public Object verifyIdempotent(ProceedingJoinPoint joinPoint, Idempotent idempotent) throws Throwable {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            return joinPoint.proceed();
        }
        HttpServletRequest request = attrs.getRequest();

        if (idempotent.mode() == Idempotent.Mode.TOKEN) {
            String token = request.getHeader(HEADER_IDEMPOTENT_TOKEN);
            if (token == null || token.isBlank()) {
                throw new BizException(ResultCode.IDEMPOTENT_REJECT, "缺少一次性幂等凭证请求头 (X-Idempotent-Token)");
            }
            // 原子读取并立即删除：返回 null 说明已过期或已被上一次提交消费掉
            String consumed = redisUtils.getAndDelete(TOKEN_PREFIX + token.trim());
            if (consumed == null) {
                throw new BizException(ResultCode.IDEMPOTENT_REJECT, "请勿重复提交，当前表单幂等凭证已核销失效");
            }
            return joinPoint.proceed();
        }

        String bizKey = request.getHeader(HEADER_IDEMPOTENT_BIZ_KEY);
        if (bizKey == null || bizKey.isBlank()) {
            throw new BizException(ResultCode.IDEMPOTENT_REJECT, "缺少业务唯一幂等键请求头 (X-Idempotent-Key)");
        }
        String callerScope = resolveCallerScope(request);
        String fullKey = BIZ_KEY_PREFIX + callerScope + ":" + request.getMethod() + ":" + request.getRequestURI() + ":" + bizKey.trim();
        String ownerToken = IdUtils.simpleUuid();
        boolean firstTime = redisUtils.setIfAbsent(fullKey, ownerToken, Duration.ofMinutes(Math.max(1, idempotent.ttlMinutes())));
        if (!firstTime) {
            throw new BizException(ResultCode.IDEMPOTENT_REJECT, "该业务单号 [" + bizKey + "] 已处理过，请勿重复推送");
        }
        try {
            return joinPoint.proceed();
        } catch (Throwable ex) {
            // 仅释放本请求持有的幂等锁，且吞掉解锁时的 Redis 异常，避免掩盖原始业务异常
            try {
                redisUtils.unlock(fullKey, ownerToken);
            } catch (Exception unlockEx) {
                log.warn("异常回滚释放幂等锁失败 [key={}]: {}", fullKey, unlockEx.getMessage());
            }
            throw ex;
        }
    }

    private String resolveCallerScope(HttpServletRequest request) {
        if (OpenApiContextHolder.get() != null) {
            return "APP_" + OpenApiContextHolder.get().appKey();
        }
        Long uid = SecurityContextUtils.getCurrentUserId();
        if (uid != null) {
            return "U_" + uid;
        }
        return "IP_" + IpUtils.extractClientIp(request::getHeader, request.getRemoteAddr());
    }
}
