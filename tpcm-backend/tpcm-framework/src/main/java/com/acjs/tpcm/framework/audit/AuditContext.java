package com.acjs.tpcm.framework.audit;

/**
 * 线程级操作审计语义摘要上下文（供删除、撤回、密钥轮换等关键写操作在变更前写入可读对象信息）。
 * <p>
 * {@link AuditLogAspect} 在 {@code finally} 块中读取并无条件调用 {@link #clear()}，杜绝线程池复用串数据。
 * </p>
 */
public final class AuditContext {

    private static final ThreadLocal<String> SUMMARY = new ThreadLocal<>();

    private AuditContext() {
    }

    public static void setSummary(String summary) {
        if (summary == null || summary.isBlank()) {
            SUMMARY.remove();
            return;
        }
        String trimmed = summary.trim();
        SUMMARY.set(trimmed.length() > 500 ? trimmed.substring(0, 500) + "..." : trimmed);
    }

    public static String getSummary() {
        return SUMMARY.get();
    }

    public static void clear() {
        SUMMARY.remove();
    }
}
