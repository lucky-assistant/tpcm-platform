package com.acjs.tpcm.common.crypto;

import javax.crypto.Cipher;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Base64;

/**
 * 国际通用 RSA 非对称加密与签名工具类
 * <p>
 * 核心特性：
 * 1. 支持 2048 位与 4096 位密钥对生成（Base64 标准 X.509 / PKCS#8 格式）；
 * 2. 支持现代高安全 {@link PaddingMode#OAEP_SHA256}（推荐，免疫自适应选择密文攻击）与传统兼容 {@link PaddingMode#PKCS1} 两种填充模式；
 * 3. 内置【超长明文自动分段加密与分段解密】机制（突破单块明文长度限制）；
 * 4. 支持标准 {@code SHA256withRSA} 私钥签名与公钥验签。
 * </p>
 */
public final class RsaUtils {

    private static final String ALGORITHM = "RSA";
    private static final String SIGN_ALGORITHM = "SHA256withRSA";
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    /**
     * RSA 填充模式枚举（自动关联单段加密保留字节开销）
     */
    public enum PaddingMode {
        /**
         * 现代高安全填充模式（推荐：OAEP with SHA-256，单块需预留 66 字节填充头）
         */
        OAEP_SHA256("RSA/ECB/OAEPWithSHA-256AndMGF1Padding", 66),

        /**
         * 传统广泛兼容填充模式（PKCS#1 v1.5，单块需预留 11 字节填充头）
         */
        PKCS1("RSA/ECB/PKCS1Padding", 11);

        private final String transformation;
        private final int overheadBytes;

        PaddingMode(String transformation, int overheadBytes) {
            this.transformation = transformation;
            this.overheadBytes = overheadBytes;
        }

        public String getTransformation() {
            return transformation;
        }

        public int getOverheadBytes() {
            return overheadBytes;
        }
    }

    /**
     * RSA Base64 密钥对载体
     */
    public record RsaKeyPair(String publicKeyBase64, String privateKeyBase64, int keyBits) {
    }

    private RsaUtils() {
    }

    /**
     * 生成默认 2048 位 RSA 密钥对
     */
    public static RsaKeyPair generateKeyPair() {
        return generateKeyPair(2048);
    }

    /**
     * 生成指定位数（2048 / 4096）的 RSA 公私钥对
     */
    public static RsaKeyPair generateKeyPair(int keyBits) {
        if (keyBits < 2048) {
            throw new IllegalArgumentException("出于安全要求，RSA 密钥长度不得低于 2048 位");
        }
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance(ALGORITHM);
            kpg.initialize(keyBits, SECURE_RANDOM);
            KeyPair pair = kpg.generateKeyPair();
            String pubB64 = Base64.getEncoder().encodeToString(pair.getPublic().getEncoded());
            String privB64 = Base64.getEncoder().encodeToString(pair.getPrivate().getEncoded());
            return new RsaKeyPair(pubB64, privB64, keyBits);
        } catch (Exception e) {
            throw new IllegalStateException("生成 RSA 密钥对失败", e);
        }
    }

    /**
     * 使用公钥加密（支持超长文本自动分段，返回 Base64 密文）
     */
    public static String encryptBase64(PaddingMode mode, String publicKeyBase64, String plainText) {
        if (mode == null) {
            throw new IllegalArgumentException("RSA 填充模式不能为空");
        }
        if (publicKeyBase64 == null || publicKeyBase64.isBlank()) {
            throw new IllegalArgumentException("RSA 公钥不能为空");
        }
        if (plainText == null) {
            throw new IllegalArgumentException("RSA 待加密明文不能为空");
        }
        try {
            PublicKey publicKey = parsePublicKey(publicKeyBase64);
            int keyBytes = (((java.security.interfaces.RSAPublicKey) publicKey).getModulus().bitLength() + 7) / 8;
            int maxBlock = keyBytes - mode.getOverheadBytes();

            Cipher cipher = Cipher.getInstance(mode.getTransformation());
            cipher.init(Cipher.ENCRYPT_MODE, publicKey);

            byte[] data = plainText.getBytes(StandardCharsets.UTF_8);
            byte[] encrypted = doSegmented(cipher, data, maxBlock);
            return Base64.getEncoder().encodeToString(encrypted);
        } catch (Exception e) {
            throw new IllegalStateException("RSA 公钥加密失败: " + e.getMessage(), e);
        }
    }

    /**
     * 使用私钥解密（支持超长分段密文自动拼接还原）
     */
    public static String decryptBase64(PaddingMode mode, String privateKeyBase64, String cipherBase64) {
        if (mode == null) {
            throw new IllegalArgumentException("RSA 填充模式不能为空");
        }
        if (privateKeyBase64 == null || privateKeyBase64.isBlank()) {
            throw new IllegalArgumentException("RSA 私钥不能为空");
        }
        if (cipherBase64 == null || cipherBase64.isBlank()) {
            throw new IllegalArgumentException("RSA 密文不能为空");
        }
        try {
            PrivateKey privateKey = parsePrivateKey(privateKeyBase64);
            int keyBytes = (((java.security.interfaces.RSAPrivateKey) privateKey).getModulus().bitLength() + 7) / 8;

            Cipher cipher = Cipher.getInstance(mode.getTransformation());
            cipher.init(Cipher.DECRYPT_MODE, privateKey);

            byte[] cipherBytes = Base64.getDecoder().decode(cipherBase64.trim());
            byte[] decrypted = doSegmented(cipher, cipherBytes, keyBytes);
            return new String(decrypted, StandardCharsets.UTF_8);
        } catch (Exception e) {
            throw new IllegalArgumentException("RSA 私钥解密失败: " + e.getMessage(), e);
        }
    }

    /**
     * SHA256withRSA 私钥数字签名（返回 Base64 签名串）
     */
    public static String signBase64(String privateKeyBase64, String data) {
        if (privateKeyBase64 == null || privateKeyBase64.isBlank()) {
            throw new IllegalArgumentException("RSA 签名私钥不能为空");
        }
        if (data == null) {
            throw new IllegalArgumentException("RSA 待签名数据不能为空");
        }
        try {
            Signature signature = Signature.getInstance(SIGN_ALGORITHM);
            signature.initSign(parsePrivateKey(privateKeyBase64));
            signature.update(data.getBytes(StandardCharsets.UTF_8));
            return Base64.getEncoder().encodeToString(signature.sign());
        } catch (Exception e) {
            throw new IllegalStateException("RSA 签名失败", e);
        }
    }

    /**
     * SHA256withRSA 公钥验签
     */
    public static boolean verifyBase64(String publicKeyBase64, String data, String signBase64) {
        if (publicKeyBase64 == null || publicKeyBase64.isBlank()
                || data == null || signBase64 == null || signBase64.isBlank()) {
            return false;
        }
        try {
            Signature signature = Signature.getInstance(SIGN_ALGORITHM);
            signature.initVerify(parsePublicKey(publicKeyBase64));
            signature.update(data.getBytes(StandardCharsets.UTF_8));
            return signature.verify(Base64.getDecoder().decode(signBase64.trim()));
        } catch (Exception e) {
            return false;
        }
    }

    private static byte[] doSegmented(Cipher cipher, byte[] data, int maxBlockSize) throws Exception {
        if (data.length == 0) {
            return cipher.doFinal(data);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        int offset = 0;
        while (offset < data.length) {
            int len = Math.min(data.length - offset, maxBlockSize);
            out.write(cipher.doFinal(data, offset, len));
            offset += len;
        }
        return out.toByteArray();
    }

    private static PublicKey parsePublicKey(String pubB64) throws Exception {
        byte[] bytes = Base64.getDecoder().decode(pubB64.trim());
        return KeyFactory.getInstance(ALGORITHM).generatePublic(new X509EncodedKeySpec(bytes));
    }

    private static PrivateKey parsePrivateKey(String privB64) throws Exception {
        byte[] bytes = Base64.getDecoder().decode(privB64.trim());
        return KeyFactory.getInstance(ALGORITHM).generatePrivate(new PKCS8EncodedKeySpec(bytes));
    }

    /**
     * 完整用法演示示例（涵盖 2048位密钥对生成、OAEP 与 PKCS1 双填充模式、超长文本自动分段加解密、签名验签）
     */
    public static void main(String[] args) {
        RsaKeyPair pair = generateKeyPair(2048);
        System.out.println("=== 1. RSA-2048 密钥对生成完成 ===");
        System.out.println("公钥前40字符: " + pair.publicKeyBase64().substring(0, 40) + "...");

        // 构造一段超过单块上限（> 256字节）的超长字符串测试自动分段加解密
        String longText = "RSA超长明文自动分段加解密验证-".repeat(25);
        for (PaddingMode mode : PaddingMode.values()) {
            String encrypted = encryptBase64(mode, pair.publicKeyBase64(), longText);
            String decrypted = decryptBase64(mode, pair.privateKeyBase64(), encrypted);
            System.out.printf("填充模式 [%-11s] | 原文长度=%d字节 | 分段还原完全一致=%b%n",
                    mode.name(), longText.getBytes(StandardCharsets.UTF_8).length, longText.equals(decrypted));
        }

        System.out.println("\n=== 2. SHA256withRSA 签名与验签演示 ===");
        String sig = signBase64(pair.privateKeyBase64(), longText);
        System.out.println("验签通过: " + verifyBase64(pair.publicKeyBase64(), longText, sig));
    }
}
