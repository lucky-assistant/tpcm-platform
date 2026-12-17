package com.acjs.tpcm.framework.audit;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * 操作安全审计声明注解
 * <p>
 * 仅标注在写操作、赋权、导出与敏感操作接口上，由 {@link AuditLogAspect} 拦截并异步发布 {@link OperAuditEvent} 入库。
 * </p>
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface AuditLog {

    /**
     * 业务模块标题（如 "用户管理"）
     */
    String module();

    /**
     * 操作分类（CREATE / UPDATE / DELETE / GRANT / EXPORT / OPENAPI 等）
     */
    String action() default "UPDATE";
}
