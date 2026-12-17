package com.acjs.tpcm.common.crypto;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 第三方系统对接（OpenAPI）标准国密签名构建与核验工具类
 * <p>
 * 既供本系统服务端 {@code OpenApiAuthFilter} 统一验签调用，
 * 也可直接将本单个 Java 文件发送给第三方外部对接团队作为签名客户端参考示例（内置完整 {@code main} 演示）！
 * </p>
 *
 * 标准规范待签名字符串格式（使用换行符 \n 连接，防字段拼接歧义漏洞）：
 * <pre>
 * appKey + "\n" + timestamp + "\n" + nonce + "\n" + httpMethodUpperCase + "\n" + requestTarget + "\n" + bodySm3Hex
 * </pre>
 * 注：
 * 1. {@code requestTarget} 为不含域名的请求路径；若请求携带 Query 查询参数，必须拼接为 {@code requestUri + "?" + queryString}
 *    （例如 {@code /tpcm/open/gateway/audits-cursor?lastId=0&limit=50}），防止查询参数被篡改；
 * 2. 若为二进制文件流上传且客户端通过 {@code X-File-Sm3} 传入预计算文件摘要，使用 {@link #signWithDigest} / {@link #verifyWithDigest}
 *    直接拼接该摘要，避免二次哈希。
 */
public final class OpenApiSignUtils {

    public static final String HEADER_APP_KEY = "X-App-Key";
    public static final String HEADER_TIMESTAMP = "X-Timestamp";
    public static final String HEADER_NONCE = "X-Nonce";
    public static final String HEADER_SIGNATURE = "X-Signature";
    public static final String HEADER_FILE_SM3 = "X-File-Sm3";

    private OpenApiSignUtils() {
    }

    /**
     * 构造规范化待签名原文串（自动对 rawBody 计算 SM3 摘要）
     *
     * @param appKey        分配的公开应用标识 AppKey
     * @param timestamp     当前毫秒时间戳字符串
     * @param nonce         随机防重放唯一串
     * @param httpMethod    请求方法（如 GET / POST）
     * @param requestTarget 不含域名的请求路径（含 context-path，若有查询参数需含 {@code ?queryString}）
     * @param rawBody       请求体原文（无请求体时传 null 或 ""）
     * @return 标准多行待签串
     */
    public static String buildCanonicalString(
            String appKey, String timestamp, String nonce, String httpMethod, String requestTarget, String rawBody) {
        String safeBody = (rawBody == null) ? "" : rawBody;
        String bodyDigest = DigestUtils.sm3Hex(safeBody);
        return buildCanonicalStringWithDigest(appKey, timestamp, nonce, httpMethod, requestTarget, bodyDigest);
    }

    /**
     * 构造规范化待签名原文串（直接接收已计算好的 SM3 十六进制摘要，适用于 {@code X-File-Sm3} 文件流场景，避免二次哈希）
     */
    public static String buildCanonicalStringWithDigest(
            String appKey, String timestamp, String nonce, String httpMethod, String requestTarget, String bodyDigestHex) {
        if (isBlank(appKey) || isBlank(timestamp) || isBlank(nonce) || isBlank(httpMethod) || isBlank(requestTarget)) {
            throw new IllegalArgumentException("OpenAPI 签名必填要素（appKey/timestamp/nonce/httpMethod/requestTarget）不能为空");
        }
        String safeDigest = (bodyDigestHex == null || bodyDigestHex.isBlank())
                ? DigestUtils.sm3Hex("")
                : bodyDigestHex.trim().toLowerCase(Locale.ROOT);
        return String.join("\n",
                appKey.trim(),
                timestamp.trim(),
                nonce.trim(),
                httpMethod.trim().toUpperCase(Locale.ROOT),
                requestTarget.trim(),
                safeDigest);
    }

    /**
     * 使用 AppSecret 计算请求签名（国密 HMAC-SM3，输出 64 位小写十六进制）
     */
    public static String sign(
            String appKey, String appSecret, String timestamp, String nonce,
            String httpMethod, String requestTarget, String rawBody) {
        String canonical = buildCanonicalString(appKey, timestamp, nonce, httpMethod, requestTarget, rawBody);
        return DigestUtils.hmacSm3Hex(appSecret, canonical);
    }

    /**
     * 使用预计算请求体/文件流 SM3 摘要计算请求签名（不进行二次摘要）
     */
    public static String signWithDigest(
            String appKey, String appSecret, String timestamp, String nonce,
            String httpMethod, String requestTarget, String bodyDigestHex) {
        String canonical = buildCanonicalStringWithDigest(
                appKey, timestamp, nonce, httpMethod, requestTarget, bodyDigestHex);
        return DigestUtils.hmacSm3Hex(appSecret, canonical);
    }

    /**
     * 服务端常量时间安全验签（防计时攻击；任一必填要素缺失均返回 false 而非抛 NPE）
     */
    public static boolean verify(
            String appKey, String appSecret, String timestamp, String nonce,
            String httpMethod, String requestTarget, String rawBody, String providedSignature) {
        if (isBlank(appKey) || isBlank(appSecret) || isBlank(timestamp) || isBlank(nonce)
                || isBlank(httpMethod) || isBlank(requestTarget) || isBlank(providedSignature)) {
            return false;
        }
        String expected = sign(appKey, appSecret, timestamp, nonce, httpMethod, requestTarget, rawBody);
        return DigestUtils.constantTimeEqualsIgnoreCase(expected, providedSignature.trim());
    }

    /**
     * 使用预计算 SM3 摘要执行服务端常量时间安全验签（适用于 {@code X-File-Sm3} 文件流场景）
     */
    public static boolean verifyWithDigest(
            String appKey, String appSecret, String timestamp, String nonce,
            String httpMethod, String requestTarget, String bodyDigestHex, String providedSignature) {
        if (isBlank(appKey) || isBlank(appSecret) || isBlank(timestamp) || isBlank(nonce)
                || isBlank(httpMethod) || isBlank(requestTarget) || isBlank(providedSignature)) {
            return false;
        }
        String expected = signWithDigest(appKey, appSecret, timestamp, nonce, httpMethod, requestTarget, bodyDigestHex);
        return DigestUtils.constantTimeEqualsIgnoreCase(expected, providedSignature.trim());
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    /**
     * 供第三方系统开发人员一键生成全套请求头 Map 的辅助方法
     */
    public static Map<String, String> buildSignedHeaders(
            String appKey, String appSecret, String httpMethod, String requestUri, String jsonBody) {
        String timestamp = String.valueOf(System.currentTimeMillis());
        String nonce = UUID.randomUUID().toString().replace("-", "");
        String signature = sign(appKey, appSecret, timestamp, nonce, httpMethod, requestUri, jsonBody);

        Map<String, String> headers = new LinkedHashMap<>();
        headers.put(HEADER_APP_KEY, appKey);
        headers.put(HEADER_TIMESTAMP, timestamp);
        headers.put(HEADER_NONCE, nonce);
        headers.put(HEADER_SIGNATURE, signature);
        return headers;
    }

    /**
     * 第三方对接调用签名完整演示（可直接发给合作方开发人员运行参考）
     */
    public static void main(String[] args) {
        String appKey = "ak_finance_demo_01";
        String appSecret = "sk_9f8e7d6c5b4a3210fedcba9876543210";
        String method = "POST";
        String uri = "/tpcm/open/gateway/sync-user";
        String jsonBody = "{\"externalBizId\":\"HR_20261129_001\",\"userAccount\":\"lisi\",\"userName\":\"李四\"}";

        Map<String, String> headers = buildSignedHeaders(appKey, appSecret, method, uri, jsonBody);
        System.out.println("=== 1. 第三方客户端生成的 HTTP 请求头 ===");
        headers.forEach((k, v) -> System.out.println(k + ": " + v));

        boolean pass = verify(appKey, appSecret, headers.get(HEADER_TIMESTAMP), headers.get(HEADER_NONCE),
                method, uri, jsonBody, headers.get(HEADER_SIGNATURE));
        boolean tamperedPass = verify(appKey, appSecret, headers.get(HEADER_TIMESTAMP), headers.get(HEADER_NONCE),
                method, uri, jsonBody.replace("李四", "王五"), headers.get(HEADER_SIGNATURE));
        System.out.println("\n=== 2. 服务端验签结果 ===");
        System.out.println("正常报文验签通过  : " + pass);
        System.out.println("篡改参数后验签拦截: " + !tamperedPass);
    }
}
