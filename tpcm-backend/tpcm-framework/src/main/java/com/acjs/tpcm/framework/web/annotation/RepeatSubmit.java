package com.acjs.tpcm.framework.web.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 防短时间重复提交注解（第一道防重防线，防手抖连点 / 网络抖动重发）
 * <p>
 * 基于【调用者身份 + 请求路径 + 入参 SM3 指纹】在指定时间窗内拦截重复提交。
 * </p>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RepeatSubmit {

    /**
     * 锁定时间窗毫秒数，默认 3000 毫秒（3 秒）
     */
    long intervalMs() default 3000L;

    /**
     * 拦截提示语
     */
    String message() default "请求正在处理中，请勿重复提交";
}
