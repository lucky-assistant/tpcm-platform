package com.acjs.tpcm.common.crypto;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link DigestUtils} 单元测试（SM3 / 密码加盐迭代 / HMAC / SHA256 / 文件摘要）
 */
class DigestUtilsTest {

    @Test
    void shouldComputeSm3AndVerifySaltedPassword() {
        String sm3 = DigestUtils.sm3Hex("abc");
        // 国密 SM3("abc") 标准测试向量
        assertEquals("66c7f0f462eeedd9d1f2d46bdc10e4e24167c4875cf2f7a2297da02b8f4ba8e0", sm3);

        String salt = DigestUtils.generateSaltHex();
        assertEquals(32, salt.length());
        String hash = DigestUtils.hashPasswordSm3("Admin@123456", salt);
        assertTrue(hash.startsWith("$pbkdf2-sm3$" + DigestUtils.DEFAULT_PBKDF2_ITERATIONS + "$"));
        assertFalse(DigestUtils.needsPasswordRehash(hash));
        assertTrue(DigestUtils.verifyPasswordSm3("Admin@123456", salt, hash));
        assertFalse(DigestUtils.verifyPasswordSm3("Wrong@123456", salt, hash));
        // 含尾随 $ 的畸形口令串不得通过校验
        assertFalse(DigestUtils.verifyPasswordSm3("Admin@123456", salt, hash + "$$"));
        assertTrue(DigestUtils.needsPasswordRehash(hash + "$$"));
        assertThrows(IllegalArgumentException.class, () -> DigestUtils.sm3StreamHex(null));
        assertThrows(IllegalArgumentException.class, () -> DigestUtils.hmacSha256Hex(null, "data"));
        assertThrows(IllegalArgumentException.class, () -> DigestUtils.hmacSha256Base64("k", null));

        // 自定义迭代轮数校验、静默升级判定与常量时间比对
        String lowIterHash = DigestUtils.hashPasswordSm3("Admin@123456", salt, 1000);
        assertTrue(DigestUtils.verifyPasswordSm3("Admin@123456", salt, lowIterHash));
        assertTrue(DigestUtils.verifyPasswordSm3("Admin@123456", salt, lowIterHash, 1000));
        assertFalse(DigestUtils.verifyPasswordSm3("Admin@123456", salt, lowIterHash, 2000));
        assertTrue(DigestUtils.needsPasswordRehash(lowIterHash));

        // 历史纯 SM3 3 轮密文兼容校验与升级标记
        String legacyHash = "829d8851fc9bb24f047fbf6a14d1a64910f538f6d902cad4a42ace3ffbd4338a";
        assertTrue(DigestUtils.verifyPasswordSm3("Admin@123456", "a1b2c3d4e5f60718293a4b5c6d7e8f90", legacyHash));
        assertTrue(DigestUtils.needsPasswordRehash(legacyHash));

        assertTrue(DigestUtils.constantTimeEquals("AbCd123", "AbCd123"));
        assertFalse(DigestUtils.constantTimeEquals("AbCd123", "abcd123"));
        assertTrue(DigestUtils.constantTimeEqualsIgnoreCase("AbCd123", "abcd123"));
    }

    @Test
    void shouldComputeHmacAndStreamFileDigests(@TempDir Path tempDir) throws Exception {
        String content = "TPCM-国密与国际摘要一致性验证";
        String hmacSm3 = DigestUtils.hmacSm3Hex("secret_key", content);
        String hmacSha256 = DigestUtils.hmacSha256Hex("secret_key", content);
        assertEquals(64, hmacSm3.length());
        assertEquals(64, hmacSha256.length());
        assertNotNull(DigestUtils.hmacSha256Base64("secret_key", content));
        assertEquals(128, DigestUtils.sha512Hex(content).length());
        assertEquals(Md5Utils.md5Hex(content), DigestUtils.md5Hex(content));

        Path file = tempDir.resolve("digest.txt");
        Files.writeString(file, content, StandardCharsets.UTF_8);
        assertEquals(DigestUtils.sm3Hex(content), DigestUtils.sm3FileHex(file));
        assertEquals(DigestUtils.sha256Hex(content), DigestUtils.sha256FileHex(file));

        try (ByteArrayInputStream in = new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8))) {
            assertEquals(DigestUtils.sha256Hex(content), DigestUtils.sha256StreamHex(in));
        }
    }
}
