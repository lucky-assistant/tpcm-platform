package com.acjs.tpcm.framework.web.aspect;

import com.acjs.tpcm.common.crypto.DigestUtils;
import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.IdUtils;
import com.acjs.tpcm.common.utils.IpUtils;
import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.security.manager.OpenApiContextHolder;
import com.acjs.tpcm.framework.security.manager.SecurityContextUtils;
import com.acjs.tpcm.framework.web.annotation.RepeatSubmit;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.validation.BindingResult;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.io.OutputStream;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * 第一道防重防线：防手抖连点 / 网络卡顿短时间重复提交注解与切面
 * <p>
 * 标注在常规后台写接口上，基于 {@code 用户标识 + 请求方法与路径 + 入参 SM3 指纹} 写入 Redis 短期占位键（默认 3000ms），拦截相同重复提交。
 * </p>
 */
@Aspect
@Component
public class RepeatSubmitAspect {

    private static final Logger log = LoggerFactory.getLogger(RepeatSubmitAspect.class);

    private static final String REPEAT_KEY_PREFIX = "tpcm:repeat:";

    private final RedisUtils redisUtils;

    public RepeatSubmitAspect(RedisUtils redisUtils) {
        this.redisUtils = redisUtils;
    }

    @Around("@annotation(repeatSubmit)")
    public Object checkRepeat(ProceedingJoinPoint joinPoint, RepeatSubmit repeatSubmit) throws Throwable {
        ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (attrs == null) {
            return joinPoint.proceed();
        }
        HttpServletRequest request = attrs.getRequest();
        Long uid = SecurityContextUtils.getCurrentUserId();
        String callerIdentity;
        if (OpenApiContextHolder.get() != null) {
            callerIdentity = "APP_" + OpenApiContextHolder.get().appKey();
        } else if (uid != null) {
            callerIdentity = "U_" + uid;
        } else {
            callerIdentity = "IP_" + IpUtils.extractClientIp(request::getHeader, request.getRemoteAddr());
        }

        List<Object> serializableArgs = new ArrayList<>();
        for (Object arg : joinPoint.getArgs()) {
            if (arg instanceof HttpServletRequest || arg instanceof HttpServletResponse
                    || arg instanceof MultipartFile || arg instanceof MultipartFile[]
                    || arg instanceof InputStream || arg instanceof OutputStream
                    || arg instanceof BindingResult) {
                continue;
            }
            if (arg instanceof Collection<?> col && !col.isEmpty() && col.iterator().next() instanceof MultipartFile) {
                continue;
            }
            serializableArgs.add(arg);
        }
        String argsPayload;
        try {
            argsPayload = JsonUtils.toJson(serializableArgs);
        } catch (Exception ex) {
            argsPayload = String.valueOf(serializableArgs);
        }
        String argsFingerprint = DigestUtils.sm3Hex(argsPayload);
        String lockKey = REPEAT_KEY_PREFIX + callerIdentity + ":" + request.getMethod() + ":" + request.getRequestURI() + ":" + argsFingerprint;
        String ownerToken = IdUtils.simpleUuid();

        boolean acquired = redisUtils.setIfAbsent(lockKey, ownerToken, Duration.ofMillis(Math.max(500L, repeatSubmit.intervalMs())));
        if (!acquired) {
            throw new BizException(ResultCode.REPEAT_SUBMIT, repeatSubmit.message());
        }
        try {
            return joinPoint.proceed();
        } catch (Throwable ex) {
            // 若本次请求因校验或异常失败，仅原子释放本请求持有的防重锁，且不因 Redis 异常掩盖原异常
            try {
                redisUtils.unlock(lockKey, ownerToken);
            } catch (Exception unlockEx) {
                log.warn("异常回滚释放防重复提交锁失败 [key={}]: {}", lockKey, unlockEx.getMessage());
            }
            throw ex;
        }
    }
}
