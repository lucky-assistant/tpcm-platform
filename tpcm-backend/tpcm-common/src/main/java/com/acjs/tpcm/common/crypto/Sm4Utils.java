package com.acjs.tpcm.common.crypto;

import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.util.encoders.Hex;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.security.Security;
import java.util.Base64;

/**
 * 国密 SM4 对称分组加密算法全模式工具类（分组长度 128 位，密钥长度 128 位 / 16 字节）
 * <p>
 * 支持灵活指定工作模式与填充模式、自定义密钥与初始化向量（IV）：
 * 1. {@link Mode#GCM}：认证加密模式（推荐生产首选，自带完整性校验防篡改，无需填充）；
 * 2. {@link Mode#CBC}：密码分组链接模式（需提供 16 字节 IV，默认 PKCS7Padding）；
 * 3. {@link Mode#CTR}：计数器流模式（需提供 16 字节 IV，NoPadding）；
 * 4. {@link Mode#ECB}：电码本模式（无需 IV，仅建议兼容老旧系统配置项加密时使用）。
 * </p>
 */
public final class Sm4Utils {

    private static final String ALGORITHM = "SM4";
    private static final int KEY_BITS = 128;
    private static final int IV_BYTES_LEN = 16;
    private static final int GCM_IV_LEN = 12;
    private static final int GCM_TAG_BITS = 128;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    static {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
    }

    /**
     * SM4 支持的标准工作模式与填充组合枚举
     */
    public enum Mode {
        GCM("SM4/GCM/NoPadding", true),
        CBC("SM4/CBC/PKCS7Padding", true),
        CTR("SM4/CTR/NoPadding", true),
        ECB("SM4/ECB/PKCS7Padding", false);

        private final String transformation;
        private final boolean requiresIv;

        Mode(String transformation, boolean requiresIv) {
            this.transformation = transformation;
            this.requiresIv = requiresIv;
        }

        public String getTransformation() {
            return transformation;
        }

        public boolean isRequiresIv() {
            return requiresIv;
        }
    }

    private Sm4Utils() {
    }

    /**
     * 随机生成 128 位（32个十六进制字符）的国密 SM4 密钥
     */
    public static String generateKeyHex() {
        try {
            KeyGenerator kg = KeyGenerator.getInstance(ALGORITHM, BouncyCastleProvider.PROVIDER_NAME);
            kg.init(KEY_BITS, SECURE_RANDOM);
            return Hex.toHexString(kg.generateKey().getEncoded());
        } catch (Exception e) {
            throw new IllegalStateException("生成 SM4 密钥失败", e);
        }
    }

    /**
     * 随机生成指定模式的初始化向量 IV（GCM 为 12 字节 24 位 Hex，CBC/CTR 为 16 字节 32 位 Hex；ECB 无需 IV 返回 {@code null}）
     */
    public static String generateIvHex(Mode mode) {
        if (mode == null) {
            throw new IllegalArgumentException("SM4 工作模式不能为空");
        }
        if (mode == Mode.ECB) {
            return null;
        }
        int len = (mode == Mode.GCM) ? GCM_IV_LEN : IV_BYTES_LEN;
        byte[] iv = new byte[len];
        SECURE_RANDOM.nextBytes(iv);
        return Hex.toHexString(iv);
    }

    /**
     * 快捷加密：默认采用安全的 CBC 模式，自动生成随机 IV 并拼接到密文前缀（格式：ivHex + ":" + cipherHex）
     * 最适合数据库敏感字段（如第三方 AppSecret）落库加密存储！
     */
    public static String encryptCbcAutoIv(String keyHex, String plainText) {
        String ivHex = generateIvHex(Mode.CBC);
        String cipherHex = encryptHex(Mode.CBC, keyHex, ivHex, plainText);
        return ivHex + ":" + cipherHex;
    }

    /**
     * 快捷解密：解析 {@link #encryptCbcAutoIv} 生成的带随机 IV 前缀密文
     */
    public static String decryptCbcAutoIv(String keyHex, String combinedCipher) {
        if (combinedCipher == null || !combinedCipher.contains(":")) {
            throw new IllegalArgumentException("SM4 组合密文格式非法，缺少 IV 分隔符");
        }
        int idx = combinedCipher.indexOf(':');
        String ivHex = combinedCipher.substring(0, idx);
        String cipherHex = combinedCipher.substring(idx + 1);
        return decryptHex(Mode.CBC, keyHex, ivHex, cipherHex);
    }

    /**
     * 通用加密（返回 Hex 十六进制密文）：支持自定义模式、密钥与 IV
     */
    public static String encryptHex(Mode mode, String keyHex, String ivHex, String plainText) {
        byte[] encrypted = process(Cipher.ENCRYPT_MODE, mode, decodeHexStrict(keyHex, "SM4 密钥"),
                ivHex == null ? null : decodeHexStrict(ivHex, "SM4 IV"),
                requirePlainBytes(plainText));
        return Hex.toHexString(encrypted);
    }

    /**
     * 通用解密（输入 Hex 十六进制密文）：支持自定义模式、密钥与 IV
     */
    public static String decryptHex(Mode mode, String keyHex, String ivHex, String cipherHex) {
        byte[] decrypted = process(Cipher.DECRYPT_MODE, mode, decodeHexStrict(keyHex, "SM4 密钥"),
                ivHex == null ? null : decodeHexStrict(ivHex, "SM4 IV"),
                decodeHexStrict(cipherHex, "SM4 密文"));
        return new String(decrypted, StandardCharsets.UTF_8);
    }

    /**
     * 通用加密（返回 Base64 密文）
     */
    public static String encryptBase64(Mode mode, String keyHex, String ivHex, String plainText) {
        byte[] encrypted = process(Cipher.ENCRYPT_MODE, mode, decodeHexStrict(keyHex, "SM4 密钥"),
                ivHex == null ? null : decodeHexStrict(ivHex, "SM4 IV"),
                requirePlainBytes(plainText));
        return Base64.getEncoder().encodeToString(encrypted);
    }

    /**
     * 通用解密（输入 Base64 密文）
     */
    public static String decryptBase64(Mode mode, String keyHex, String ivHex, String cipherBase64) {
        if (cipherBase64 == null || cipherBase64.isBlank()) {
            throw new IllegalArgumentException("SM4 Base64 密文不能为空");
        }
        byte[] decrypted = process(Cipher.DECRYPT_MODE, mode, decodeHexStrict(keyHex, "SM4 密钥"),
                ivHex == null ? null : decodeHexStrict(ivHex, "SM4 IV"),
                Base64.getDecoder().decode(cipherBase64.trim()));
        return new String(decrypted, StandardCharsets.UTF_8);
    }

    /**
     * 高级底层入口：支持直接传入任意自定义 transformation 字符串（如 "SM4/CBC/NoPadding"）
     */
    public static byte[] processCustom(int cipherMode, String transformation, byte[] keyBytes, byte[] ivBytes, byte[] input) {
        if (transformation == null || transformation.isBlank()) {
            throw new IllegalArgumentException("SM4 transformation 不能为空");
        }
        if (keyBytes == null || keyBytes.length != 16) {
            throw new IllegalArgumentException("国密 SM4 密钥长度必须严格为 16 字节（32位十六进制字符）");
        }
        if (input == null) {
            throw new IllegalArgumentException("SM4 输入字节数组不能为空");
        }
        String upperTransform = transformation.toUpperCase(java.util.Locale.ROOT);
        if (upperTransform.contains("/GCM/") && (ivBytes == null || ivBytes.length == 0)) {
            throw new IllegalArgumentException("SM4 GCM 模式必须提供有效的 IV 初始化向量");
        }
        try {
            Cipher cipher = Cipher.getInstance(transformation, BouncyCastleProvider.PROVIDER_NAME);
            SecretKeySpec keySpec = new SecretKeySpec(keyBytes, ALGORITHM);
            if (upperTransform.contains("/GCM/")) {
                cipher.init(cipherMode, keySpec, new GCMParameterSpec(GCM_TAG_BITS, ivBytes));
            } else if (!upperTransform.contains("/ECB/") && ivBytes != null && ivBytes.length > 0) {
                cipher.init(cipherMode, keySpec, new IvParameterSpec(ivBytes));
            } else {
                cipher.init(cipherMode, keySpec);
            }
            return cipher.doFinal(input);
        } catch (Exception e) {
            throw new IllegalStateException("国密 SM4 加解密执行失败 [" + transformation + "]: " + e.getMessage(), e);
        }
    }

    private static byte[] process(int cipherMode, Mode mode, byte[] keyBytes, byte[] ivBytes, byte[] input) {
        if (mode == null) {
            throw new IllegalArgumentException("SM4 工作模式不能为空");
        }
        if (mode.isRequiresIv() && (ivBytes == null || ivBytes.length == 0)) {
            throw new IllegalArgumentException("SM4 " + mode.name() + " 模式必须提供有效的 IV 初始化向量");
        }
        return processCustom(cipherMode, mode.getTransformation(), keyBytes, ivBytes, input);
    }

    private static byte[] decodeHexStrict(String hex, String label) {
        if (hex == null || hex.isBlank()) {
            throw new IllegalArgumentException(label + "不能为空");
        }
        return Hex.decode(hex.trim());
    }

    private static byte[] requirePlainBytes(String plainText) {
        if (plainText == null) {
            throw new IllegalArgumentException("SM4 待加密明文不能为空");
        }
        return plainText.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * 完整用法演示示例（涵盖密钥生成、GCM/CBC/CTR/ECB 全模式加解密、Hex/Base64 输出）
     */
    public static void main(String[] args) {
        String plain = "可信管理平台-SM4国密对称多模式测试载荷-2026!";
        String keyHex = generateKeyHex();
        System.out.println("生成的 128位 SM4 密钥(Hex): " + keyHex);

        for (Mode mode : Mode.values()) {
            String ivHex = mode.isRequiresIv() ? generateIvHex(mode) : null;
            String cipherHex = encryptHex(mode, keyHex, ivHex, plain);
            String restored = decryptHex(mode, keyHex, ivHex, cipherHex);
            System.out.printf("模式 [%-3s] | IV=%-24s | 密文长度=%d | 还原一致=%b%n",
                    mode.name(), ivHex == null ? "无需IV" : ivHex.substring(0, Math.min(16, ivHex.length())) + "...",
                    cipherHex.length(), plain.equals(restored));
        }

        System.out.println("\n=== 自动拼接随机 IV 的 CBC 存储模式演示 ===");
        String autoCipher = encryptCbcAutoIv(keyHex, plain);
        System.out.println("组合密文: " + autoCipher);
        System.out.println("解密结果: " + decryptCbcAutoIv(keyHex, autoCipher));
    }
}
