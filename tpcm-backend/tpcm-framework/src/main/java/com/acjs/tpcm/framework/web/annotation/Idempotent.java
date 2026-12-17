package com.acjs.tpcm.framework.web.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 跨时间窗幂等防重注解（第二道防重防线，按需标注在核心交易或第三方推送接口上）
 * <p>
 * 支持两种模式：
 * 1. {@link Mode#TOKEN}：校验并原子核销请求头 {@code X-Idempotent-Token} 一次性令牌（消费即焚）；
 * 2. {@link Mode#BIZ_KEY}：锁定请求头 {@code X-Idempotent-Key} 外部业务单号，有效期内仅执行一次。
 * </p>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface Idempotent {

    enum Mode {
        /** 校验并原子销毁一次性幂等令牌 X-Idempotent-Token */
        TOKEN,
        /** 校验外部唯一业务幂等键 X-Idempotent-Key 在有效期内只执行一次 */
        BIZ_KEY
    }

    Mode mode() default Mode.TOKEN;

    /**
     * BIZ_KEY 模式下幂等记录保留分钟数，默认 1440 分钟（24 小时）
     */
    int ttlMinutes() default 1440;
}
