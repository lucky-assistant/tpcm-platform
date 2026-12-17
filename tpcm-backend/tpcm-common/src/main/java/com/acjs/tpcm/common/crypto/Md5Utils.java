package com.acjs.tpcm.common.crypto;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Locale;

/**
 * 通用 MD5 摘要计算与校验工具类（纯 JDK 实现，零框架耦合）
 * <p>
 * 覆盖高频业务场景：
 * 1. 字符串与字节数组 32 位小写 / 大写 MD5 及 16 位短摘要计算；
 * 2. 加盐 MD5 与常量时间安全比对校验（兼容大小写）；
 * 3. 大文件与输入流 8KB 缓冲流式 MD5 计算（防大文件 OOM）。
 * </p>
 * <p>
 * <b>安全警示</b>：MD5 已存在已知碰撞弱点，<b>仅限用于文件指纹去重、ETag 生成、非安全完整性校验或对接历史第三方签名规范</b>；
 * 严禁用于用户口令存储或高安全接口防篡改签名（口令与高安全签名请统一使用 {@link DigestUtils#hashPasswordSm3} / {@link DigestUtils#hmacSm3Hex} / {@link DigestUtils#sha256Hex}）。
 * </p>
 */
public final class Md5Utils {

    private static final String ALGORITHM = "MD5";
    private static final int STREAM_BUFFER_SIZE = 8192;
    private static final HexFormat LOWER_HEX = HexFormat.of();

    private Md5Utils() {
    }

    /**
     * 计算字节数组的原始 16 字节 MD5 摘要
     *
     * @param data 原始字节数组（为 null 时返回空数组）
     * @return 16 字节原始摘要
     */
    public static byte[] md5(byte[] data) {
        if (data == null) {
            return new byte[0];
        }
        return createDigest().digest(data);
    }

    /**
     * 计算字节数组的 32 位小写十六进制 MD5 摘要
     *
     * @param data 原始字节数组
     * @return 32 位小写十六进制摘要；入参为 null 时返回 null
     */
    public static String md5Hex(byte[] data) {
        if (data == null) {
            return null;
        }
        return LOWER_HEX.formatHex(md5(data));
    }

    /**
     * 计算 UTF-8 字符串的 32 位小写十六进制 MD5 摘要
     *
     * @param text 原始字符串
     * @return 32 位小写十六进制摘要；入参为 null 时返回 null
     */
    public static String md5Hex(String text) {
        if (text == null) {
            return null;
        }
        return md5Hex(text.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 计算 UTF-8 字符串的 32 位大写十六进制 MD5 摘要
     *
     * @param text 原始字符串
     * @return 32 位大写十六进制摘要；入参为 null 时返回 null
     */
    public static String md5HexUpper(String text) {
        String lower = md5Hex(text);
        return lower == null ? null : lower.toUpperCase(Locale.ROOT);
    }

    /**
     * 计算 UTF-8 字符串的 16 位短 MD5 摘要（取 32 位小写摘要的第 8~24 位）
     *
     * @param text 原始字符串
     * @return 16 位小写十六进制短摘要；入参为 null 时返回 null
     */
    public static String md5Short16(String text) {
        String full = md5Hex(text);
        return full == null ? null : full.substring(8, 24);
    }

    /**
     * 计算加盐 MD5 摘要（格式：{@code salt + ":" + text}）
     *
     * @param text 原始字符串
     * @param salt 盐值（可为 null，按空串处理）
     * @return 32 位小写十六进制摘要；text 为 null 时返回 null
     */
    public static String md5WithSalt(String text, String salt) {
        if (text == null) {
            return null;
        }
        String safeSalt = (salt == null) ? "" : salt;
        return md5Hex(safeSalt + ":" + text);
    }

    /**
     * 流式计算输入流的 32 位小写 MD5 摘要（恒定 8KB 缓冲，适合大文件防 OOM）
     *
     * @param inputStream 输入流（调用方负责关闭）
     * @return 32 位小写十六进制 MD5 摘要
     * @throws IOException 读取流发生 I/O 异常时抛出
     */
    public static String md5StreamHex(InputStream inputStream) throws IOException {
        if (inputStream == null) {
            throw new IllegalArgumentException("待计算 MD5 的输入流不能为空");
        }
        MessageDigest md = createDigest();
        byte[] buffer = new byte[STREAM_BUFFER_SIZE];
        int read;
        while ((read = inputStream.read(buffer)) != -1) {
            md.update(buffer, 0, read);
        }
        return LOWER_HEX.formatHex(md.digest());
    }

    /**
     * 流式计算本地文件的 32 位小写 MD5 摘要
     *
     * @param file 目标文件路径
     * @return 32 位小写十六进制 MD5 摘要
     */
    public static String md5FileHex(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            throw new IllegalArgumentException("待计算 MD5 的文件不存在: " + file);
        }
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
            return md5StreamHex(in);
        } catch (IOException e) {
            throw new UncheckedIOException("计算文件 MD5 失败: " + file, e);
        }
    }

    /**
     * 校验字符串与预期 MD5 摘要是否一致（常量时间比对，忽略大小写与首尾空白）
     *
     * @param text        原始字符串
     * @param expectedHex 预期 32 位或 16 位十六进制 MD5
     * @return true 表示一致
     */
    public static boolean verify(String text, String expectedHex) {
        if (text == null || expectedHex == null || expectedHex.isBlank()) {
            return false;
        }
        String cleanExpected = expectedHex.trim();
        String actual = cleanExpected.length() == 16 ? md5Short16(text) : md5Hex(text);
        return DigestUtils.constantTimeEqualsIgnoreCase(actual, cleanExpected);
    }

    /**
     * 校验加盐字符串与预期 MD5 摘要是否一致（常量时间比对）
     *
     * @param text        原始字符串
     * @param salt        盐值
     * @param expectedHex 预期 32 位十六进制 MD5
     * @return true 表示一致
     */
    public static boolean verifyWithSalt(String text, String salt, String expectedHex) {
        if (text == null || expectedHex == null || expectedHex.isBlank()) {
            return false;
        }
        return DigestUtils.constantTimeEqualsIgnoreCase(md5WithSalt(text, salt), expectedHex.trim());
    }

    private static MessageDigest createDigest() {
        try {
            return MessageDigest.getInstance(ALGORITHM);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 摘要算法不可用", e);
        }
    }

    /**
     * 完整用法演示示例（可直接运行）
     */
    public static void main(String[] args) throws Exception {
        String sample = "TPCM-MD5-文件指纹演示";
        System.out.println("=== 1. 字符串 MD5 计算 ===");
        String md5Lower = md5Hex(sample);
        System.out.println("32位小写 : " + md5Lower);
        System.out.println("32位大写 : " + md5HexUpper(sample));
        System.out.println("16位短码 : " + md5Short16(sample));
        System.out.println("摘要校验 : " + verify(sample, md5Lower.toUpperCase(Locale.ROOT)));

        System.out.println("\n=== 2. 加盐 MD5 演示 ===");
        String salt = "ks_salt_01";
        String salted = md5WithSalt(sample, salt);
        System.out.println("加盐结果 : " + salted);
        System.out.println("加盐核验 : " + verifyWithSalt(sample, salt, salted));

        System.out.println("\n=== 3. 流式与文件 MD5 演示 ===");
        try (InputStream in = new ByteArrayInputStream(sample.getBytes(StandardCharsets.UTF_8))) {
            System.out.println("流式计算一致: " + md5Lower.equals(md5StreamHex(in)));
        }
        Path tempFile = Files.createTempFile("tpcm-md5-demo-", ".txt");
        try {
            Files.writeString(tempFile, sample, StandardCharsets.UTF_8);
            System.out.println("文件 MD5 一致: " + md5Lower.equals(md5FileHex(tempFile)));
        } finally {
            Files.deleteIfExists(tempFile);
        }
    }
}
