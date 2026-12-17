package com.acjs.tpcm.framework.security.annotation;
import com.acjs.tpcm.framework.security.manager.AnonymousUrlRegistry;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 公开免登录放行注解
 * <p>
 * 标注于 Controller 类或具体接口方法上时，项目启动阶段由 {@link AnonymousUrlRegistry} 自动扫描提取路由路径，
 * 动态注入 Spring Security 的 {@code permitAll()} 白名单中，彻底告别在安全配置类中硬编码零散 URL 字符串！
 * 注意：放开登录校验不等于放开安全防护，匿名接口依然受 XSS 清洗保护，且建议配合 {@code @RateLimit} 按 IP 限流。
 * </p>
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AnonymousAccess {
}
