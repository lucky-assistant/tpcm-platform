package com.acjs.tpcm.framework.security.manager;

/**
 * 第三方系统调用（OpenAPI）请求身份线程上下文持有器
 * <p>
 * 作用：
 * 当外部合作系统通过验签进入业务 Controller/Service 查询“归属私有数据”时，
 * 业务代码直接调用 {@code OpenApiContextHolder.getAppKey()} 拼接数据库 {@code WHERE} 过滤条件，
 * 绝不轻信第三方在请求参数中自报的身份，从根源上杜绝 A 合作方偷查 B 合作方数据的水平越权漏洞！
 * </p>
 */
public final class OpenApiContextHolder {

    public record OpenCallerInfo(Long appId, String appKey, String appName) {
    }

    private static final ThreadLocal<OpenCallerInfo> HOLDER = new ThreadLocal<>();

    private OpenApiContextHolder() {
    }

    public static void set(OpenCallerInfo info) {
        HOLDER.set(info);
    }

    public static OpenCallerInfo get() {
        return HOLDER.get();
    }

    public static String getAppKey() {
        OpenCallerInfo info = HOLDER.get();
        return info == null ? null : info.appKey();
    }

    public static String getAppName() {
        OpenCallerInfo info = HOLDER.get();
        return info == null ? null : info.appName();
    }

    public static void clear() {
        HOLDER.remove();
    }
}
