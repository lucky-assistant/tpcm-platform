package com.acjs.tpcm.common.crypto;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * 国际通用 AES 对称加密算法全模式工具类（纯 JDK 实现，零三方依赖）
 * <p>
 * 支持 128 / 192 / 256 位三种密钥长度，支持切换 GCM（推荐认证加密模式）、CBC、CTR、ECB 四种工作模式，
 * 支持自定义密钥与 IV 初始化向量，提供 Hex 与 Base64 两种编码输出。
 * </p>
 */
public final class AesUtils {

    private static final String ALGORITHM = "AES";
    private static final int GCM_TAG_BITS = 128;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final HexFormat LOWER_HEX = HexFormat.of();

    /**
     * AES 标准工作模式枚举
     */
    public enum Mode {
        GCM("AES/GCM/NoPadding", 12),
        CBC("AES/CBC/PKCS5Padding", 16),
        CTR("AES/CTR/NoPadding", 16),
        ECB("AES/ECB/PKCS5Padding", 0);

        private final String transformation;
        private final int ivLengthBytes;

        Mode(String transformation, int ivLengthBytes) {
            this.transformation = transformation;
            this.ivLengthBytes = ivLengthBytes;
        }

        public String getTransformation() {
            return transformation;
        }

        public int getIvLengthBytes() {
            return ivLengthBytes;
        }
    }

    private AesUtils() {
    }

    /**
     * 生成指定位数（128 / 192 / 256）的随机 AES 密钥（返回 Hex 字符串）
     */
    public static String generateKeyHex(int keyBits) {
        if (keyBits != 128 && keyBits != 192 && keyBits != 256) {
            throw new IllegalArgumentException("AES 密钥位数仅支持 128、192 或 256 位");
        }
        try {
            KeyGenerator kg = KeyGenerator.getInstance(ALGORITHM);
            kg.init(keyBits, SECURE_RANDOM);
            return LOWER_HEX.formatHex(kg.generateKey().getEncoded());
        } catch (Exception e) {
            throw new IllegalStateException("生成 AES 密钥失败", e);
        }
    }

    /**
     * 按工作模式生成对应长度的随机 IV 初始化向量（Hex 字符串）
     */
    public static String generateIvHex(Mode mode) {
        if (mode == null) {
            throw new IllegalArgumentException("AES 工作模式不能为空");
        }
        if (mode.getIvLengthBytes() == 0) {
            return null;
        }
        byte[] iv = new byte[mode.getIvLengthBytes()];
        SECURE_RANDOM.nextBytes(iv);
        return LOWER_HEX.formatHex(iv);
    }

    public static String encryptHex(Mode mode, String keyHex, String ivHex, String plainText) {
        byte[] out = process(Cipher.ENCRYPT_MODE, mode, decodeHexStrict(keyHex, "AES 密钥"),
                ivHex == null ? null : decodeHexStrict(ivHex, "AES IV"),
                requirePlainBytes(plainText));
        return LOWER_HEX.formatHex(out);
    }

    public static String decryptHex(Mode mode, String keyHex, String ivHex, String cipherHex) {
        byte[] out = process(Cipher.DECRYPT_MODE, mode, decodeHexStrict(keyHex, "AES 密钥"),
                ivHex == null ? null : decodeHexStrict(ivHex, "AES IV"),
                decodeHexStrict(cipherHex, "AES 密文"));
        return new String(out, StandardCharsets.UTF_8);
    }

    public static String encryptBase64(Mode mode, String keyHex, String ivHex, String plainText) {
        byte[] out = process(Cipher.ENCRYPT_MODE, mode, decodeHexStrict(keyHex, "AES 密钥"),
                ivHex == null ? null : decodeHexStrict(ivHex, "AES IV"),
                requirePlainBytes(plainText));
        return Base64.getEncoder().encodeToString(out);
    }

    public static String decryptBase64(Mode mode, String keyHex, String ivHex, String cipherBase64) {
        if (cipherBase64 == null || cipherBase64.isBlank()) {
            throw new IllegalArgumentException("AES Base64 密文不能为空");
        }
        byte[] out = process(Cipher.DECRYPT_MODE, mode, decodeHexStrict(keyHex, "AES 密钥"),
                ivHex == null ? null : decodeHexStrict(ivHex, "AES IV"),
                Base64.getDecoder().decode(cipherBase64.trim()));
        return new String(out, StandardCharsets.UTF_8);
    }

    private static byte[] process(int opMode, Mode mode, byte[] keyBytes, byte[] ivBytes, byte[] input) {
        if (mode == null) {
            throw new IllegalArgumentException("AES 工作模式不能为空");
        }
        if (keyBytes == null || (keyBytes.length != 16 && keyBytes.length != 24 && keyBytes.length != 32)) {
            throw new IllegalArgumentException("AES 密钥长度必须为 16/24/32 字节（对应 128/192/256 位）");
        }
        int expectedIvLen = mode.getIvLengthBytes();
        if (expectedIvLen > 0 && (ivBytes == null || ivBytes.length != expectedIvLen)) {
            throw new IllegalArgumentException(
                    "AES " + mode.name() + " 模式必须提供 " + expectedIvLen + " 字节的 IV 初始化向量");
        }
        try {
            Cipher cipher = Cipher.getInstance(mode.getTransformation());
            SecretKeySpec keySpec = new SecretKeySpec(keyBytes, ALGORITHM);
            if (mode == Mode.GCM) {
                cipher.init(opMode, keySpec, new GCMParameterSpec(GCM_TAG_BITS, ivBytes));
            } else if (expectedIvLen > 0) {
                cipher.init(opMode, keySpec, new IvParameterSpec(ivBytes));
            } else {
                cipher.init(opMode, keySpec);
            }
            return cipher.doFinal(input);
        } catch (Exception e) {
            throw new IllegalStateException("AES 加解密失败 [" + mode.name() + "]: " + e.getMessage(), e);
        }
    }

    private static byte[] decodeHexStrict(String hex, String label) {
        if (hex == null || hex.isBlank()) {
            throw new IllegalArgumentException(label + "不能为空");
        }
        return LOWER_HEX.parseHex(hex.trim());
    }

    private static byte[] requirePlainBytes(String plainText) {
        if (plainText == null) {
            throw new IllegalArgumentException("AES 待加密明文不能为空");
        }
        return plainText.getBytes(StandardCharsets.UTF_8);
    }

    /**
     * 完整用法演示示例（涵盖 128/256 位密钥生成，GCM/CBC/CTR/ECB 全模式切换与 Base64/Hex 编码）
     */
    public static void main(String[] args) {
        String plain = "TPCM-AES-256-多模式国际加密测试数据";
        String key256 = generateKeyHex(256);
        System.out.println("生成的 AES-256 密钥(Hex): " + key256);

        for (Mode mode : Mode.values()) {
            String iv = generateIvHex(mode);
            String cipherB64 = encryptBase64(mode, key256, iv, plain);
            String decrypted = decryptBase64(mode, key256, iv, cipherB64);
            System.out.printf("AES 模式 [%-3s] | Base64密文=%s... | 还原验证=%b%n",
                    mode.name(), cipherB64.substring(0, Math.min(20, cipherB64.length())), plain.equals(decrypted));
        }
    }
}
