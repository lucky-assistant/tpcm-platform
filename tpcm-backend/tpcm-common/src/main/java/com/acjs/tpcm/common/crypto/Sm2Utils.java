package com.acjs.tpcm.common.crypto;

import org.bouncycastle.asn1.gm.GMNamedCurves;
import org.bouncycastle.asn1.x9.X9ECParameters;
import org.bouncycastle.crypto.engines.SM2Engine;
import org.bouncycastle.crypto.params.ECDomainParameters;
import org.bouncycastle.crypto.params.ECPrivateKeyParameters;
import org.bouncycastle.crypto.params.ECPublicKeyParameters;
import org.bouncycastle.crypto.params.ParametersWithID;
import org.bouncycastle.crypto.params.ParametersWithRandom;
import org.bouncycastle.crypto.signers.SM2Signer;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.bouncycastle.math.ec.ECPoint;
import org.bouncycastle.util.BigIntegers;
import org.bouncycastle.util.encoders.Hex;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Security;
import java.security.spec.ECGenParameterSpec;
import org.bouncycastle.jcajce.provider.asymmetric.ec.BCECPrivateKey;
import org.bouncycastle.jcajce.provider.asymmetric.ec.BCECPublicKey;

/**
 * 国密 SM2 椭圆曲线非对称加密与数字签名工具类（基于 sm2p256v1 标准曲线）
 * <p>
 * 关键工程适配亮点：
 * 1. 采用国家密码管理局最新标准 {@code C1C3C2} 密文排列模式（同时支持切换旧版 {@code C1C2C3}）；
 * 2. 完美兼容前端主流国密库 {@code sm-crypto}：前端 {@code sm2.doEncrypt(msg, pubKey, 1)} 输出的密文通常省略了首字节 {@code 04}，
 *    本工具类解密时自动识别是否含 {@code 04} 前缀并自动补齐，彻底解决前后端 SM2 联调解密失败的经典难题！
 * 3. 支持 SM2 数字签名与验签（默认国家标准 {@code 1234567812345678} 用户身份标识，亦支持自定义 {@code userId}）。
 * </p>
 */
public final class Sm2Utils {

    private static final String CURVE_NAME = "sm2p256v1";
    private static final byte[] DEFAULT_USER_ID = "1234567812345678".getBytes(StandardCharsets.UTF_8);
    private static final X9ECParameters X9_EC_PARAMETERS = GMNamedCurves.getByName(CURVE_NAME);
    private static final ECDomainParameters EC_DOMAIN_PARAMETERS = new ECDomainParameters(
            X9_EC_PARAMETERS.getCurve(), X9_EC_PARAMETERS.getG(), X9_EC_PARAMETERS.getN());
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();

    static {
        if (Security.getProvider(BouncyCastleProvider.PROVIDER_NAME) == null) {
            Security.addProvider(new BouncyCastleProvider());
        }
    }

    /**
     * SM2 十六进制公私钥对载体
     *
     * @param publicKeyHex  非压缩公钥（04 开头的 130 位十六进制字符串，可直接下发前端 sm-crypto 使用）
     * @param privateKeyHex 私钥（64 位定长十六进制字符串，服务端严格保密）
     */
    public record Sm2KeyPair(String publicKeyHex, String privateKeyHex) {
    }

    private Sm2Utils() {
    }

    /**
     * 生成一对全新的国密 SM2 公私钥对（Hex 编码）
     */
    public static Sm2KeyPair generateKeyPair() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC", BouncyCastleProvider.PROVIDER_NAME);
            kpg.initialize(new ECGenParameterSpec(CURVE_NAME), SECURE_RANDOM);
            KeyPair keyPair = kpg.generateKeyPair();
            BCECPublicKey pubKey = (BCECPublicKey) keyPair.getPublic();
            BCECPrivateKey privKey = (BCECPrivateKey) keyPair.getPrivate();

            // 公钥采用 04 开头的非压缩格式（65字节 = 130位Hex）；私钥固定补齐至 32字节 = 64位Hex
            String pubHex = Hex.toHexString(pubKey.getQ().getEncoded(false));
            String privHex = Hex.toHexString(BigIntegers.asUnsignedByteArray(32, privKey.getD()));
            return new Sm2KeyPair(pubHex, privHex);
        } catch (Exception e) {
            throw new IllegalStateException("生成国密 SM2 密钥对失败", e);
        }
    }

    /**
     * 使用 SM2 公钥加密字符串（默认标准 C1C3C2 模式，返回 04 开头的十六进制密文）
     */
    public static String encryptHex(String publicKeyHex, String plainText) {
        return encryptHex(publicKeyHex, plainText, SM2Engine.Mode.C1C3C2);
    }

    /**
     * 使用 SM2 公钥按指定密文排列模式（C1C3C2 / C1C2C3）加密字符串
     */
    public static String encryptHex(String publicKeyHex, String plainText, SM2Engine.Mode mode) {
        if (publicKeyHex == null || publicKeyHex.isBlank()) {
            throw new IllegalArgumentException("SM2 公钥不能为空");
        }
        if (plainText == null) {
            throw new IllegalArgumentException("SM2 待加密明文不能为空");
        }
        byte[] data = plainText.getBytes(StandardCharsets.UTF_8);
        ECPoint point = X9_EC_PARAMETERS.getCurve().decodePoint(Hex.decode(normalizePublicKeyHex(publicKeyHex)));
        ECPublicKeyParameters pubParams = new ECPublicKeyParameters(point, EC_DOMAIN_PARAMETERS);

        SM2Engine engine = new SM2Engine(mode == null ? SM2Engine.Mode.C1C3C2 : mode);
        engine.init(true, new ParametersWithRandom(pubParams, SECURE_RANDOM));
        try {
            byte[] encrypted = engine.processBlock(data, 0, data.length);
            return Hex.toHexString(encrypted);
        } catch (Exception e) {
            throw new IllegalStateException("SM2 公钥加密失败: " + e.getMessage(), e);
        }
    }

    /**
     * 使用 SM2 私钥解密十六进制密文（默认标准 C1C3C2 模式，自动兼容前端 sm-crypto 无 04 前缀密文）
     */
    public static String decryptHex(String privateKeyHex, String cipherHex) {
        return decryptHex(privateKeyHex, cipherHex, SM2Engine.Mode.C1C3C2);
    }

    /**
     * 使用 SM2 私钥按指定模式解密十六进制密文
     */
    public static String decryptHex(String privateKeyHex, String cipherHex, SM2Engine.Mode mode) {
        if (privateKeyHex == null || privateKeyHex.isBlank()) {
            throw new IllegalArgumentException("SM2 私钥不能为空");
        }
        if (cipherHex == null || cipherHex.isBlank()) {
            throw new IllegalArgumentException("SM2 待解密密文不能为空");
        }
        String normalizedCipher = cipherHex.trim();
        BigInteger d = new BigInteger(1, Hex.decode(privateKeyHex.trim()));
        ECPrivateKeyParameters privParams = new ECPrivateKeyParameters(d, EC_DOMAIN_PARAMETERS);
        SM2Engine.Mode targetMode = (mode == null ? SM2Engine.Mode.C1C3C2 : mode);

        // 前端 sm-crypto 输出不含 04 前缀；若 C1.x 恰好以 0x04 开头（约 1/256 概率），直接按含 04 解密会失败，自动补 04 重试一次
        boolean startsWith04 = normalizedCipher.startsWith("04");
        String firstAttempt = startsWith04 ? normalizedCipher : ("04" + normalizedCipher);
        try {
            return processDecrypt(privParams, targetMode, firstAttempt);
        } catch (Exception firstEx) {
            if (startsWith04) {
                try {
                    return processDecrypt(privParams, targetMode, "04" + normalizedCipher);
                } catch (Exception ignored) {
                }
            }
            throw new IllegalArgumentException("SM2 私钥解密失败（密文损坏或密钥不匹配）: " + firstEx.getMessage(), firstEx);
        }
    }

    private static String processDecrypt(ECPrivateKeyParameters privParams, SM2Engine.Mode mode, String cipherHexWith04)
            throws Exception {
        byte[] cipherBytes = Hex.decode(cipherHexWith04);
        SM2Engine engine = new SM2Engine(mode);
        engine.init(false, privParams);
        byte[] decrypted = engine.processBlock(cipherBytes, 0, cipherBytes.length);
        return new String(decrypted, StandardCharsets.UTF_8);
    }

    /**
     * SM2 私钥数字签名（使用国标默认 userId = "1234567812345678"）
     */
    public static String signHex(String privateKeyHex, String data) {
        return signHex(privateKeyHex, DEFAULT_USER_ID, data);
    }

    /**
     * SM2 私钥数字签名（支持自定义 userId 字节数组）
     */
    public static String signHex(String privateKeyHex, byte[] userId, String data) {
        if (privateKeyHex == null || privateKeyHex.isBlank()) {
            throw new IllegalArgumentException("SM2 签名私钥不能为空");
        }
        if (data == null) {
            throw new IllegalArgumentException("SM2 待签名数据不能为空");
        }
        BigInteger d = new BigInteger(1, Hex.decode(privateKeyHex.trim()));
        ECPrivateKeyParameters privParams = new ECPrivateKeyParameters(d, EC_DOMAIN_PARAMETERS);
        ParametersWithRandom randomParams = new ParametersWithRandom(privParams, SECURE_RANDOM);
        ParametersWithID idParams = new ParametersWithID(randomParams, userId == null ? DEFAULT_USER_ID : userId);

        SM2Signer signer = new SM2Signer();
        signer.init(true, idParams);
        byte[] msgBytes = data.getBytes(StandardCharsets.UTF_8);
        signer.update(msgBytes, 0, msgBytes.length);
        try {
            return Hex.toHexString(signer.generateSignature());
        } catch (Exception e) {
            throw new IllegalStateException("SM2 签名生成失败: " + e.getMessage(), e);
        }
    }

    /**
     * SM2 公钥验证数字签名（默认 userId）
     */
    public static boolean verifyHex(String publicKeyHex, String data, String signatureHex) {
        return verifyHex(publicKeyHex, DEFAULT_USER_ID, data, signatureHex);
    }

    /**
     * SM2 公钥验证数字签名（支持自定义 userId）
     */
    public static boolean verifyHex(String publicKeyHex, byte[] userId, String data, String signatureHex) {
        if (publicKeyHex == null || publicKeyHex.isBlank() || data == null || signatureHex == null || signatureHex.isBlank()) {
            return false;
        }
        try {
            ECPoint point = X9_EC_PARAMETERS.getCurve().decodePoint(Hex.decode(normalizePublicKeyHex(publicKeyHex)));
            ECPublicKeyParameters pubParams = new ECPublicKeyParameters(point, EC_DOMAIN_PARAMETERS);
            ParametersWithID idParams = new ParametersWithID(pubParams, userId == null ? DEFAULT_USER_ID : userId);

            SM2Signer signer = new SM2Signer();
            signer.init(false, idParams);
            byte[] msgBytes = data.getBytes(StandardCharsets.UTF_8);
            signer.update(msgBytes, 0, msgBytes.length);
            return signer.verifySignature(Hex.decode(signatureHex.trim()));
        } catch (Exception e) {
            return false;
        }
    }

    private static String normalizePublicKeyHex(String pubHex) {
        String clean = pubHex.trim();
        // 裸非压缩公钥为 64 字节（128 位 Hex）；无论 X 坐标首字节是否恰好为 0x04（1/256 概率），长度 128 均须补齐 04 前缀
        if (clean.length() == 128) {
            return "04" + clean;
        }
        return clean;
    }

    /**
     * 完整用法演示示例（涵盖密钥对生成、标准 C1C3C2 与兼容前端无 04 前缀加解密、默认与自定义 userId 签名验签）
     */
    public static void main(String[] args) {
        Sm2KeyPair keyPair = generateKeyPair();
        System.out.println("=== 1. 生成国密 SM2 密钥对 ===");
        System.out.println("公钥(130位Hex): " + keyPair.publicKeyHex());
        System.out.println("私钥(64位Hex) : " + keyPair.privateKeyHex());

        System.out.println("\n=== 2. 标准 C1C3C2 加解密及前端 sm-crypto 无 04 前缀兼容演示 ===");
        String secretPayload = "1764420000000|Admin@123456";
        String cipherWith04 = encryptHex(keyPair.publicKeyHex(), secretPayload);
        String cipherWithout04 = cipherWith04.substring(2); // 模拟前端 sm-crypto 去掉首字节 04
        System.out.println("标准解密结果       : " + decryptHex(keyPair.privateKeyHex(), cipherWith04));
        System.out.println("兼容无04前缀解密结果: " + decryptHex(keyPair.privateKeyHex(), cipherWithout04));

        System.out.println("\n=== 3. 国密 SM2 数字签名与验签演示 ===");
        String doc = "重要电子公文摘要内容-2026";
        String sig = signHex(keyPair.privateKeyHex(), doc);
        System.out.println("SM2 签名值 : " + sig);
        System.out.println("原报文验签 : " + verifyHex(keyPair.publicKeyHex(), doc, sig));
        System.out.println("篡改后验签 : " + verifyHex(keyPair.publicKeyHex(), doc + "-篡改", sig));
    }
}
