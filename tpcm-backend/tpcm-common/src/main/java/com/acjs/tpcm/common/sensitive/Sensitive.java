package com.acjs.tpcm.common.sensitive;

import com.fasterxml.jackson.annotation.JacksonAnnotationsInside;
import tools.jackson.databind.annotation.JsonSerialize;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * VO 字段级自动脱敏注解
 * <p>
 * 标注于响应 VO 的 String 字段上，Jackson 序列化输出给前端或第三方系统时自动按指定策略掩码，
 * 无需在业务层到处手动编写字符串截取代码。
 * </p>
 */
@Target(ElementType.FIELD)
@Retention(RetentionPolicy.RUNTIME)
@JacksonAnnotationsInside
@JsonSerialize(using = SensitiveJsonSerializer.class)
public @interface Sensitive {

    /**
     * 指定脱敏规则策略
     */
    SensitiveStrategy value();
}
