package com.acjs.tpcm.common.crypto;

import org.bouncycastle.crypto.digests.SM3Digest;
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator;
import org.bouncycastle.crypto.macs.HMac;
import org.bouncycastle.crypto.params.KeyParameter;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.util.encoders.Hex;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Security;
import java.util.Base64;
import java.util.Locale;

/**
 * 摘要与消息认证码（MAC）工具类
 * <p>
 * 支持国密与国际标准摘要能力：
 * 1. 国密 SM3 摘要、高熵随机盐生成、PBKDF2-HMAC-SM3 口令派生与校验（支持自描述算法与轮数前缀）、HMAC-SM3；
 * 2. 国际标准 SHA-256、SHA-512、HMAC-SHA256；
 * 3. 大文件流式摘要计算（8KB 缓冲读取，避免大文件占满内存）；
 * 4. 常量时间摘要比对（防计时侧信道攻击）。
 * </p>
 */
public final class DigestUtils {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    public static final String PASSWORD_ALGO_PBKDF2_SM3 = "pbkdf2-sm3";
    public static final int DEFAULT_PBKDF2_ITERATIONS = 200_000;
    private static final int PBKDF2_KEY_BITS = 256;
    private static final int LEGACY_SM3_ITERATIONS = 3;
    private static final int STREAM_BUFFER_SIZE = 8192;

    static {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
    }

    private DigestUtils() {
    }

    // ========================================================================
    // 一、 国密 SM3 摘要、加盐口令杂凑与 HMAC-SM3
    // ========================================================================

    /**
     * 计算字节数组的国密 SM3 摘要（返回 32 字节原始数组）
     */
    public static byte[] sm3(byte[] data) {
        if (data == null) {
            return new byte[0];
        }
        SM3Digest digest = new SM3Digest();
        digest.update(data, 0, data.length);
        byte[] result = new byte[digest.getDigestSize()];
        digest.doFinal(result, 0);
        return result;
    }

    /**
     * 计算字符串的国密 SM3 十六进制小写摘要（64个十六进制字符）
     */
    public static String sm3Hex(String text) {
        if (text == null) {
            return null;
        }
        return Hex.toHexString(sm3(text.getBytes(StandardCharsets.UTF_8)));
    }

    /**
     * 生成高熵安全随机盐值（32位十六进制字符串，16字节熵）
     */
    public static String generateSaltHex() {
        byte[] saltBytes = new byte[16];
        SECURE_RANDOM.nextBytes(saltBytes);
        return Hex.toHexString(saltBytes);
    }

    /**
     * 用户密码专用：PBKDF2-HMAC-SM3 口令派生（默认 200,000 轮）
     * <p>
     * 返回自描述格式 {@code $pbkdf2-sm3$<iterations>$<64位Hex>}，便于未来平滑升级算法或调整迭代轮数。
     * </p>
     */
    public static String hashPasswordSm3(String plainPassword, String saltHex) {
        return hashPasswordSm3(plainPassword, saltHex, DEFAULT_PBKDF2_ITERATIONS);
    }

    /**
     * 用户密码专用：PBKDF2-HMAC-SM3 指定轮数口令派生
     *
     * @param plainPassword 明文口令
     * @param saltHex       用户独立随机盐值（推荐 32 位 Hex，16 字节熵）
     * @param iterations    迭代次数（最小为 1）
     * @return 自描述口令密文 {@code $pbkdf2-sm3$<iterations>$<64位Hex>}
     */
    public static String hashPasswordSm3(String plainPassword, String saltHex, int iterations) {
        if (plainPassword == null || saltHex == null) {
            throw new IllegalArgumentException("密码与盐值均不能为空");
        }
        int rounds = Math.max(1, iterations);
        String derivedHex = derivePbkdf2HmacSm3Hex(plainPassword, saltHex, rounds);
        return "$" + PASSWORD_ALGO_PBKDF2_SM3 + "$" + rounds + "$" + derivedHex;
    }

    /**
     * 校验明文密码与库内密文是否一致（自动识别自描述算法与轮数，同时兼容历史纯 SM3 3 轮密文，常量时间比对）
     */
    public static boolean verifyPasswordSm3(String plainPassword, String saltHex, String storedHash) {
        if (plainPassword == null || saltHex == null || storedHash == null || storedHash.isBlank()) {
            return false;
        }
        String trimmed = storedHash.trim();
        if (trimmed.startsWith("$")) {
            String[] parts = trimmed.split("\\$", -1);
            // 期望格式: ["", "pbkdf2-sm3", "<iterations>", "<hashHex>"]
            if (parts.length != 4) {
                return false;
            }
            String algo = parts[1];
            int rounds;
            try {
                rounds = Integer.parseInt(parts[2]);
            } catch (NumberFormatException e) {
                return false;
            }
            if (rounds < 1) {
                return false;
            }
            if (PASSWORD_ALGO_PBKDF2_SM3.equals(algo)) {
                String computed = derivePbkdf2HmacSm3Hex(plainPassword, saltHex, rounds);
                return constantTimeEqualsIgnoreCase(computed, parts[3]);
            }
            return false;
        }
        // 兼容历史纯 SM3 3 轮密文，登录校验通过后可由上层静默升级为 PBKDF2-HMAC-SM3
        return verifyLegacySm3(plainPassword, saltHex, trimmed, LEGACY_SM3_ITERATIONS);
    }

    /**
     * 校验明文密码与指定轮数的口令密文是否一致（常量时间比对）
     */
    public static boolean verifyPasswordSm3(
            String plainPassword, String saltHex, String storedHash, int expectedIterations) {
        if (plainPassword == null || saltHex == null || storedHash == null || storedHash.isBlank()) {
            return false;
        }
        int rounds = Math.max(1, expectedIterations);
        String trimmed = storedHash.trim();
        if (trimmed.startsWith("$")) {
            String[] parts = trimmed.split("\\$", -1);
            if (parts.length != 4 || !PASSWORD_ALGO_PBKDF2_SM3.equals(parts[1])) {
                return false;
            }
            int parsedRounds;
            try {
                parsedRounds = Integer.parseInt(parts[2]);
            } catch (NumberFormatException e) {
                return false;
            }
            if (parsedRounds != rounds) {
                return false;
            }
            String computed = derivePbkdf2HmacSm3Hex(plainPassword, saltHex, rounds);
            return constantTimeEqualsIgnoreCase(computed, parts[3]);
        }
        return verifyLegacySm3(plainPassword, saltHex, trimmed, rounds);
    }

    /**
     * 判断已存储的密码密文是否需要静默升级（算法变更或迭代次数低于当前默认值时返回 true）
     */
    public static boolean needsPasswordRehash(String storedHash) {
        if (storedHash == null || storedHash.isBlank()) {
            return true;
        }
        String trimmed = storedHash.trim();
        if (!trimmed.startsWith("$")) {
            return true;
        }
        String[] parts = trimmed.split("\\$", -1);
        if (parts.length != 4 || !PASSWORD_ALGO_PBKDF2_SM3.equals(parts[1])) {
            return true;
        }
        try {
            int rounds = Integer.parseInt(parts[2]);
            return rounds < DEFAULT_PBKDF2_ITERATIONS;
        } catch (NumberFormatException e) {
            return true;
        }
    }

    private static String derivePbkdf2HmacSm3Hex(String plainPassword, String saltHex, int iterations) {
        byte[] passwordBytes = plainPassword.getBytes(StandardCharsets.UTF_8);
        byte[] saltBytes = decodeSaltBytes(saltHex);
        PKCS5S2ParametersGenerator generator = new PKCS5S2ParametersGenerator(new SM3Digest());
        generator.init(passwordBytes, saltBytes, iterations);
        KeyParameter keyParam = (KeyParameter) generator.generateDerivedMacParameters(PBKDF2_KEY_BITS);
        return Hex.toHexString(keyParam.getKey());
    }

    private static byte[] decodeSaltBytes(String saltHex) {
        if (saltHex.length() >= 2 && (saltHex.length() & 1) == 0 && saltHex.matches("^[0-9a-fA-F]+$")) {
            return Hex.decode(saltHex);
        }
        return saltHex.getBytes(StandardCharsets.UTF_8);
    }

    private static boolean verifyLegacySm3(String plainPassword, String saltHex, String expectedHashHex, int iterations) {
        int rounds = Math.max(1, iterations);
        byte[] combined = (saltHex + ":" + plainPassword).getBytes(StandardCharsets.UTF_8);
        byte[] hashed = sm3(combined);
        byte[] saltBytes = saltHex.getBytes(StandardCharsets.UTF_8);
        for (int i = 1; i < rounds; i++) {
            byte[] nextInput = new byte[hashed.length + saltBytes.length];
            System.arraycopy(hashed, 0, nextInput, 0, hashed.length);
            System.arraycopy(saltBytes, 0, nextInput, hashed.length, saltBytes.length);
            hashed = sm3(nextInput);
        }
        return constantTimeEqualsIgnoreCase(Hex.toHexString(hashed), expectedHashHex);
    }

    /**
     * 计算国密 HMAC-SM3 消息认证码（返回 64 位十六进制字符串，常用于第三方 OpenAPI 防篡改签名）
     */
    public static String hmacSm3Hex(String secretKey, String data) {
        if (secretKey == null || data == null) {
            throw new IllegalArgumentException("HMAC-SM3 密钥与待签名数据均不能为空");
        }
        HMac hmac = new HMac(new SM3Digest());
        byte[] keyBytes = secretKey.getBytes(StandardCharsets.UTF_8);
        byte[] dataBytes = data.getBytes(StandardCharsets.UTF_8);
        hmac.init(new KeyParameter(keyBytes));
        hmac.update(dataBytes, 0, dataBytes.length);
        byte[] out = new byte[hmac.getMacSize()];
        hmac.doFinal(out, 0);
        return Hex.toHexString(out);
    }

    /**
     * 流式计算输入流（如几十兆上传附件）的国密 SM3 摘要，恒定 8KB 内存开销防 OOM
     */
    public static String sm3StreamHex(InputStream inputStream) throws IOException {
        if (inputStream == null) {
            throw new IllegalArgumentException("待计算 SM3 的输入流不能为空");
        }
        SM3Digest digest = new SM3Digest();
        byte[] buffer = new byte[STREAM_BUFFER_SIZE];
        int read;
        while ((read = inputStream.read(buffer)) != -1) {
            digest.update(buffer, 0, read);
        }
        byte[] out = new byte[digest.getDigestSize()];
        digest.doFinal(out, 0);
        return Hex.toHexString(out);
    }

    /**
     * 流式计算本地文件的国密 SM3 摘要
     *
     * @param file 目标文件路径
     * @return 64 位小写十六进制 SM3 摘要
     */
    public static String sm3FileHex(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            throw new IllegalArgumentException("待计算 SM3 的文件不存在: " + file);
        }
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
            return sm3StreamHex(in);
        } catch (IOException e) {
            throw new UncheckedIOException("计算文件 SM3 摘要失败: " + file, e);
        }
    }

    // ========================================================================
    // 二、 国际通用 SHA-256 / SHA-512 / HMAC-SHA256 / MD5 委托
    // ========================================================================

    public static String sha256Hex(String text) {
        return jdkDigestHex("SHA-256", text);
    }

    /**
     * 流式计算输入流的 SHA-256 摘要（恒定 8KB 缓冲防 OOM）
     */
    public static String sha256StreamHex(InputStream inputStream) throws IOException {
        if (inputStream == null) {
            throw new IllegalArgumentException("待计算 SHA-256 的输入流不能为空");
        }
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] buffer = new byte[STREAM_BUFFER_SIZE];
            int read;
            while ((read = inputStream.read(buffer)) != -1) {
                md.update(buffer, 0, read);
            }
            return Hex.toHexString(md.digest());
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 摘要算法不可用", e);
        }
    }

    /**
     * 流式计算本地文件的 SHA-256 摘要
     */
    public static String sha256FileHex(Path file) {
        if (file == null || !Files.isRegularFile(file)) {
            throw new IllegalArgumentException("待计算 SHA-256 的文件不存在: " + file);
        }
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
            return sha256StreamHex(in);
        } catch (IOException e) {
            throw new UncheckedIOException("计算文件 SHA-256 摘要失败: " + file, e);
        }
    }

    public static String sha512Hex(String text) {
        return jdkDigestHex("SHA-512", text);
    }

    /**
     * 计算字符串的 MD5 十六进制小写摘要（委托 {@link Md5Utils#md5Hex(String)}，仅限非安全完整性校验/文件去重）
     */
    public static String md5Hex(String text) {
        return Md5Utils.md5Hex(text);
    }

    /**
     * 流式计算输入流的 MD5 摘要（委托 {@link Md5Utils#md5StreamHex(InputStream)}）
     */
    public static String md5StreamHex(InputStream inputStream) throws IOException {
        return Md5Utils.md5StreamHex(inputStream);
    }

    public static String hmacSha256Hex(String secretKey, String data) {
        if (secretKey == null || data == null) {
            throw new IllegalArgumentException("HMAC-SHA256 密钥与待签名数据均不能为空");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secretKey.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return Hex.toHexString(raw);
        } catch (Exception e) {
            throw new IllegalStateException("计算 HMAC-SHA256 失败", e);
        }
    }

    public static String hmacSha256Base64(String secretKey, String data) {
        if (secretKey == null || data == null) {
            throw new IllegalArgumentException("HMAC-SHA256 密钥与待签名数据均不能为空");
        }
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secretKey.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] raw = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(raw);
        } catch (Exception e) {
            throw new IllegalStateException("计算 HMAC-SHA256 Base64 失败", e);
        }
    }

    /**
     * 常量时间安全字符串比对（严格区分大小写，适用于 Base64 签名、Token、密钥等场景）
     */
    public static boolean constantTimeEquals(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(
                a.getBytes(StandardCharsets.UTF_8),
                b.getBytes(StandardCharsets.UTF_8));
    }

    /**
     * 忽略大小写的常量时间安全字符串比对（适用于 Hex 十六进制摘要与签名，固定 {@link Locale#ROOT} 避开区域设置陷阱）
     */
    public static boolean constantTimeEqualsIgnoreCase(String a, String b) {
        if (a == null || b == null) {
            return false;
        }
        return MessageDigest.isEqual(
                a.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8),
                b.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8));
    }

    private static String jdkDigestHex(String algorithm, String text) {
        if (text == null) {
            return null;
        }
        try {
            MessageDigest md = MessageDigest.getInstance(algorithm);
            return Hex.toHexString(md.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("摘要算法不可用: " + algorithm, e);
        }
    }

    /**
     * 完整用法演示示例（涵盖 SM3、密码加盐哈希校验、HMAC-SM3、SHA256、流式文件摘要）
     */
    public static void main(String[] args) throws Exception {
        String rawText = "国密与国际摘要一致性验证示例";
        System.out.println("=== 1. 基础摘要计算演示 ===");
        System.out.println("国密 SM3 Hex   : " + sm3Hex(rawText));
        System.out.println("SHA-256 Hex   : " + sha256Hex(rawText));
        System.out.println("SHA-512 Hex   : " + sha512Hex(rawText));
        System.out.println("MD5 Hex(仅指纹): " + md5Hex(rawText));

        System.out.println("\n=== 2. 用户密码随机盐多轮 SM3 迭代存储与核验演示 ===");
        String fixedDemoSalt = "a1b2c3d4e5f60718293a4b5c6d7e8f90";
        String adminHash = hashPasswordSm3("Admin@123456", fixedDemoSalt);
        System.out.println("固定演示盐值  : " + fixedDemoSalt);
        System.out.println("Admin@123456 哈希值: " + adminHash);
        System.out.println("正确密码核验结果: " + verifyPasswordSm3("Admin@123456", fixedDemoSalt, adminHash));
        System.out.println("错误密码核验结果: " + verifyPasswordSm3("Wrong@123", fixedDemoSalt, adminHash));

        System.out.println("\n=== 3. 消息认证码 HMAC-SM3 与 HMAC-SHA256 演示 ===");
        String appSecret = "sk_demo_secret_2026";
        System.out.println("HMAC-SM3    : " + hmacSm3Hex(appSecret, rawText));
        System.out.println("HMAC-SHA256 : " + hmacSha256Hex(appSecret, rawText));

        System.out.println("\n=== 4. 流式大文件 SM3 摘要演示 ===");
        try (InputStream in = new ByteArrayInputStream(rawText.getBytes(StandardCharsets.UTF_8))) {
            System.out.println("流式 SM3 结果一致: " + sm3StreamHex(in).equals(sm3Hex(rawText)));
        }
    }
}
