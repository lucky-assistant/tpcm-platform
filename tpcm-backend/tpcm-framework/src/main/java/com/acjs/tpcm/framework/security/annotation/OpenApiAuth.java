package com.acjs.tpcm.framework.security.annotation;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 第三方外部系统调用（OpenAPI）鉴权声明注解
 * <p>
 * 贴在对外开放的 Controller 方法上（建议统一放在 {@code /tpcm/open/**} 路由下）：
 * - 当 {@code value} 为空时，只要是通过了 {@code AppKey + HMAC-SM3签名} 核验的合法启用态第三方凭证均可调用；
 * - 当指定了 {@code value}（例如 {@code @OpenApiAuth("open:user:sync")}）时，若该第三方应用配置了接口范围限制（Scope），
 *   则必须包含该权限码方可通过！
 * </p>
 */
@Target({ElementType.METHOD, ElementType.TYPE})
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface OpenApiAuth {

    /**
     * 该开放接口要求的权限范围编码（如 "open:order:query"），留空表示不限制具体子权限
     */
    String value() default "";

    /**
     * 开放接口中文功能说明（供后台第三方应用凭证管理页可视化勾选展示）
     */
    String desc() default "";
}
