package com.acjs.tpcm.common.crypto;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 国密与国际加解密及 OpenAPI 签名套件单元测试（AES / SM4 / SM2 / RSA / OpenApiSignUtils）
 */
class CryptoSuiteTest {

    @Test
    void shouldEncryptAndDecryptAesAcrossAllModes() {
        String plain = "TPCM-AES-测试载荷-2026";
        String key256 = AesUtils.generateKeyHex(256);
        assertEquals(64, key256.length());
        for (AesUtils.Mode mode : AesUtils.Mode.values()) {
            String iv = AesUtils.generateIvHex(mode);
            String cipherHex = AesUtils.encryptHex(mode, key256, iv, plain);
            assertEquals(plain, AesUtils.decryptHex(mode, key256, iv, cipherHex));

            String cipherB64 = AesUtils.encryptBase64(mode, key256, iv, plain);
            assertEquals(plain, AesUtils.decryptBase64(mode, key256, iv, cipherB64));
        }
        assertThrows(IllegalArgumentException.class,
                () -> AesUtils.encryptHex(AesUtils.Mode.GCM, key256, null, plain));
        assertThrows(IllegalArgumentException.class,
                () -> AesUtils.encryptHex(AesUtils.Mode.CBC, key256, "001122", plain));
    }

    @Test
    void shouldEncryptAndDecryptSm4AcrossAllModes() {
        String plain = "TPCM-SM4-国密对称加密载荷";
        String key = Sm4Utils.generateKeyHex();
        assertEquals(32, key.length());
        for (Sm4Utils.Mode mode : Sm4Utils.Mode.values()) {
            String iv = mode.isRequiresIv() ? Sm4Utils.generateIvHex(mode) : null;
            String cipherHex = Sm4Utils.encryptHex(mode, key, iv, plain);
            assertEquals(plain, Sm4Utils.decryptHex(mode, key, iv, cipherHex));

            String cipherB64 = Sm4Utils.encryptBase64(mode, key, iv, plain);
            assertEquals(plain, Sm4Utils.decryptBase64(mode, key, iv, cipherB64));
        }

        String autoCombined = Sm4Utils.encryptCbcAutoIv(key, plain);
        assertEquals(plain, Sm4Utils.decryptCbcAutoIv(key, autoCombined));
        // ECB 模式 generateIvHex 返回 null，mode 为 null 抛异常，且 processCustom 对 ECB 忽略冗余 IV 不崩溃
        assertNull(Sm4Utils.generateIvHex(Sm4Utils.Mode.ECB));
        assertThrows(IllegalArgumentException.class, () -> Sm4Utils.generateIvHex(null));
        byte[] keyBytes = org.bouncycastle.util.encoders.Hex.decode(key);
        byte[] ecbCipher = Sm4Utils.processCustom(
                javax.crypto.Cipher.ENCRYPT_MODE, "SM4/ECB/PKCS7Padding",
                keyBytes, new byte[16], plain.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        byte[] ecbRestored = Sm4Utils.processCustom(
                javax.crypto.Cipher.DECRYPT_MODE, "SM4/ECB/PKCS7Padding",
                keyBytes, new byte[16], ecbCipher);
        assertEquals(plain, new String(ecbRestored, java.nio.charset.StandardCharsets.UTF_8));
        assertThrows(IllegalArgumentException.class,
                () -> Sm4Utils.processCustom(javax.crypto.Cipher.ENCRYPT_MODE, null, keyBytes, null, new byte[1]));
        assertThrows(IllegalArgumentException.class, () -> Sm4Utils.encryptHex(Sm4Utils.Mode.CBC, null, "00", plain));
        assertThrows(IllegalArgumentException.class, () -> Sm4Utils.encryptHex(Sm4Utils.Mode.ECB, key, null, null));
    }

    @Test
    void shouldEncryptDecryptAndSignWithSm2IncludingNo04Compat() {
        Sm2Utils.Sm2KeyPair pair = Sm2Utils.generateKeyPair();
        assertEquals(130, pair.publicKeyHex().length());
        assertEquals(64, pair.privateKeyHex().length());

        String plain = "1764420000000|Admin@123456";
        String cipher = Sm2Utils.encryptHex(pair.publicKeyHex(), plain);
        assertEquals(plain, Sm2Utils.decryptHex(pair.privateKeyHex(), cipher));
        // 模拟前端 sm-crypto 去掉首字节 04
        assertEquals(plain, Sm2Utils.decryptHex(pair.privateKeyHex(), cipher.substring(2)));

        String sig = Sm2Utils.signHex(pair.privateKeyHex(), plain);
        assertTrue(Sm2Utils.verifyHex(pair.publicKeyHex(), plain, sig));
        assertFalse(Sm2Utils.verifyHex(pair.publicKeyHex(), plain + "!", sig));
    }

    @Test
    void shouldSupportRsaSegmentedCryptoAndSignature() {
        RsaUtils.RsaKeyPair pair = RsaUtils.generateKeyPair(2048);
        String longText = "RSA超长明文自动分段测试-".repeat(25);
        for (RsaUtils.PaddingMode mode : RsaUtils.PaddingMode.values()) {
            String cipher = RsaUtils.encryptBase64(mode, pair.publicKeyBase64(), longText);
            assertEquals(longText, RsaUtils.decryptBase64(mode, pair.privateKeyBase64(), cipher));
        }
        String sig = RsaUtils.signBase64(pair.privateKeyBase64(), longText);
        assertTrue(RsaUtils.verifyBase64(pair.publicKeyBase64(), longText, sig));
        assertFalse(RsaUtils.verifyBase64(pair.publicKeyBase64(), longText + "tamper", sig));
        // 空明文也能正常加解密还原，空参明确抛 IllegalArgumentException
        String emptyCipher = RsaUtils.encryptBase64(RsaUtils.PaddingMode.OAEP_SHA256, pair.publicKeyBase64(), "");
        assertEquals("", RsaUtils.decryptBase64(RsaUtils.PaddingMode.OAEP_SHA256, pair.privateKeyBase64(), emptyCipher));
        assertThrows(IllegalArgumentException.class,
                () -> RsaUtils.encryptBase64(RsaUtils.PaddingMode.OAEP_SHA256, null, "x"));
    }

    @Test
    void shouldSignAndVerifyOpenApiHeaders() {
        String appKey = "ak_demo_01";
        String secret = "sk_demo_secret_01";
        String body = "{\"user\":\"lisi\"}";
        Map<String, String> headers = OpenApiSignUtils.buildSignedHeaders(
                appKey, secret, "POST", "/tpcm/open/gateway/sync", body);

        assertTrue(OpenApiSignUtils.verify(
                appKey, secret,
                headers.get(OpenApiSignUtils.HEADER_TIMESTAMP),
                headers.get(OpenApiSignUtils.HEADER_NONCE),
                "POST", "/tpcm/open/gateway/sync", body,
                headers.get(OpenApiSignUtils.HEADER_SIGNATURE)));

        assertFalse(OpenApiSignUtils.verify(
                appKey, secret,
                headers.get(OpenApiSignUtils.HEADER_TIMESTAMP),
                headers.get(OpenApiSignUtils.HEADER_NONCE),
                "POST", "/tpcm/open/gateway/sync", "{\"user\":\"wangwu\"}",
                headers.get(OpenApiSignUtils.HEADER_SIGNATURE)));

        // 验证带查询参数的 requestTarget 参与签名且防篡改
        String targetWithQuery = "/tpcm/open/gateway/audits-cursor?lastId=10&limit=50";
        Map<String, String> queryHeaders = OpenApiSignUtils.buildSignedHeaders(
                appKey, secret, "GET", targetWithQuery, "");
        assertTrue(OpenApiSignUtils.verify(
                appKey, secret,
                queryHeaders.get(OpenApiSignUtils.HEADER_TIMESTAMP),
                queryHeaders.get(OpenApiSignUtils.HEADER_NONCE),
                "GET", targetWithQuery, "",
                queryHeaders.get(OpenApiSignUtils.HEADER_SIGNATURE)));
        assertFalse(OpenApiSignUtils.verify(
                appKey, secret,
                queryHeaders.get(OpenApiSignUtils.HEADER_TIMESTAMP),
                queryHeaders.get(OpenApiSignUtils.HEADER_NONCE),
                "GET", "/tpcm/open/gateway/audits-cursor?lastId=99&limit=50", "",
                queryHeaders.get(OpenApiSignUtils.HEADER_SIGNATURE)));

        // 验证 multipart 预计算 X-File-Sm3 摘要验签（不二次哈希）
        String fileSm3 = DigestUtils.sm3Hex("binary-file-content");
        String ts = String.valueOf(System.currentTimeMillis());
        String nonce = "nonce123456";
        String fileSig = OpenApiSignUtils.signWithDigest(appKey, secret, ts, nonce, "POST", "/tpcm/open/upload", fileSm3);
        assertTrue(OpenApiSignUtils.verifyWithDigest(appKey, secret, ts, nonce, "POST", "/tpcm/open/upload", fileSm3, fileSig));
        assertFalse(OpenApiSignUtils.verify(appKey, secret, ts, nonce, "POST", "/tpcm/open/upload", fileSm3, fileSig));
        // 必填要素缺失时应安全返回 false，不抛 NPE
        assertFalse(OpenApiSignUtils.verify(null, secret, ts, nonce, "POST", "/tpcm/open/upload", "", fileSig));
        assertFalse(OpenApiSignUtils.verifyWithDigest(appKey, null, ts, nonce, "POST", "/tpcm/open/upload", fileSm3, fileSig));
    }

    @Test
    void shouldMatchBuiltinSqlSeedPasswordsWithDistinctSalts() {
        // admin / sysadmin / secadmin / audadmin 使用各自独立随机盐值，默认初始化密码均为 Trust@14723（PBKDF2-HMAC-SM3 200,000 轮）
        assertTrue(DigestUtils.verifyPasswordSm3(
                "Trust@14723",
                "a1b2c3d4e5f60718293a4b5c6d7e8f90",
                "$pbkdf2-sm3$200000$b41af868161b5ba1bd76ed25ef0a40263ea83db4e924a903b9809315c8b13929"));
        assertTrue(DigestUtils.verifyPasswordSm3(
                "Trust@14723",
                "b2c3d4e5f60718293a4b5c6d7e8f90a1",
                "$pbkdf2-sm3$200000$6e4b312201a4e34c76648fa81e825ff046e8ad60ced952c9329087d63a1cb398"));
        assertTrue(DigestUtils.verifyPasswordSm3(
                "Trust@14723",
                "c3d4e5f60718293a4b5c6d7e8f90a1b2",
                "$pbkdf2-sm3$200000$60e50516a437237686a7f5c69ed6937b0bd0c92253e310ef6672a4113de566e6"));
        assertTrue(DigestUtils.verifyPasswordSm3(
                "Trust@14723",
                "d4e5f60718293a4b5c6d7e8f90a1b2c3",
                "$pbkdf2-sm3$200000$80f71a2f5d5d4bd657ad0f8b2573bfe0c8d4bc4dd13ba436514532b10c69101b"));
    }
}
