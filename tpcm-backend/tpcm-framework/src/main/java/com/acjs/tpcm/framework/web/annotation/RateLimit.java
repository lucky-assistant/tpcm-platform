package com.acjs.tpcm.framework.web.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 轻量级接口访问限流注解（按需贴在登录、获取验证码、导出等敏感接口上）
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RateLimit {

    enum LimitType {
        /** 按客户端真实 IP 独立限流（默认，适合登录/验证码等公开接口） */
        IP,
        /** 按当前登录用户 ID 独立限流 */
        USER,
        /** 全局共享限流（适合重资源导出接口） */
        GLOBAL
    }

    /**
     * 限流维度，默认按客户端真实 IP
     */
    LimitType limitType() default LimitType.IP;

    /**
     * 统计时间窗口长度（秒），默认 60 秒
     */
    int windowSeconds() default 60;

    /**
     * 时间窗口内允许的最大请求次数，默认 30 次
     */
    int maxRequests() default 30;

    /**
     * 超出阈值时的提示语
     */
    String message() default "访问过于频繁，请稍后再试";
}
