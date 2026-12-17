package com.acjs.tpcm.common.utils;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 通用编码转换工具类（Base64 / URL-Safe Base64 / Hex / URL / HTML，纯 JDK 实现）
 * <p>
 * 统一编码调用入口，避免业务代码混用 JDK Base64、BouncyCastle Hex 与带受检异常的旧版 URLEncoder。
 * </p>
 */
public final class CodecUtils {

    private static final HexFormat LOWER_HEX = HexFormat.of();

    private CodecUtils() {
    }

    // ========================================================================
    // 一、 Base64 与 URL-Safe Base64
    // ========================================================================

    public static String base64Encode(byte[] bytes) {
        return bytes == null ? null : Base64.getEncoder().encodeToString(bytes);
    }

    public static String base64Encode(String text) {
        return text == null ? null : base64Encode(text.getBytes(StandardCharsets.UTF_8));
    }

    public static byte[] base64Decode(String base64) {
        return base64 == null ? null : Base64.getDecoder().decode(base64.trim());
    }

    public static String base64DecodeToString(String base64) {
        return base64 == null ? null : new String(base64Decode(base64), StandardCharsets.UTF_8);
    }

    /**
     * URL 安全 Base64 编码（无末尾 {@code =} 填充，适用于 JWT/查询参数/文件名）
     */
    public static String base64UrlEncode(byte[] bytes) {
        return bytes == null ? null : Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String base64UrlEncode(String text) {
        return text == null ? null : base64UrlEncode(text.getBytes(StandardCharsets.UTF_8));
    }

    public static byte[] base64UrlDecode(String base64Url) {
        return base64Url == null ? null : Base64.getUrlDecoder().decode(base64Url.trim());
    }

    public static String base64UrlDecodeToString(String base64Url) {
        return base64Url == null ? null : new String(base64UrlDecode(base64Url), StandardCharsets.UTF_8);
    }

    // ========================================================================
    // 二、 十六进制 Hex 编解码（JDK 原生 HexFormat）
    // ========================================================================

    public static String hexEncode(byte[] bytes) {
        return bytes == null ? null : LOWER_HEX.formatHex(bytes);
    }

    public static byte[] hexDecode(String hex) {
        return hex == null ? null : LOWER_HEX.parseHex(hex.trim());
    }

    // ========================================================================
    // 三、 URL UTF-8 编解码
    // ========================================================================

    /**
     * 标准 UTF-8 URL 编码（空格编码为 {@code %20} 而非 {@code +}，兼容路径段与 RFC 5987 文件名）
     */
    public static String urlEncode(String text) {
        if (text == null) {
            return null;
        }
        return URLEncoder.encode(text, StandardCharsets.UTF_8).replace("+", "%20");
    }

    public static String urlDecode(String encoded) {
        if (encoded == null) {
            return null;
        }
        return URLDecoder.decode(encoded, StandardCharsets.UTF_8);
    }

    // ========================================================================
    // 四、 HTML 基础特殊字符转义与反转义
    // ========================================================================

    public static String escapeHtml(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        StringBuilder sb = new StringBuilder(text.length() + 16);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&#39;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    public static String unescapeHtml(String html) {
        if (html == null || html.isEmpty()) {
            return html;
        }
        return html
                .replace("&#39;", "'")
                .replace("&quot;", "\"")
                .replace("&gt;", ">")
                .replace("&lt;", "<")
                .replace("&amp;", "&");
    }

    /**
     * 完整用法演示示例（可直接运行）
     */
    public static void main(String[] args) {
        String text = "可信管理平台 & <编码测试>";
        String b64 = base64Encode(text);
        System.out.println("Base64     : " + b64 + " -> 还原: " + base64DecodeToString(b64));

        String b64Url = base64UrlEncode(text);
        System.out.println("Base64Url  : " + b64Url + " -> 还原: " + base64UrlDecodeToString(b64Url));

        String hex = hexEncode(text.getBytes(StandardCharsets.UTF_8));
        System.out.println("Hex        : " + hex);

        String urlEnc = urlEncode("中文 报告.xlsx");
        System.out.println("URL Encode : " + urlEnc + " -> 还原: " + urlDecode(urlEnc));

        String htmlEsc = escapeHtml(text);
        System.out.println("HTML转义   : " + htmlEsc + " -> 还原: " + unescapeHtml(htmlEsc));
    }
}
