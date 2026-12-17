package com.acjs.tpcm.common.crypto;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link Md5Utils} 单元测试
 */
class Md5UtilsTest {

    @Test
    void shouldComputeStandardMd5Variants() {
        // 标准测试向量：MD5("hello") = 5d41402abc4b2a76b9719d911017c592
        assertEquals("5d41402abc4b2a76b9719d911017c592", Md5Utils.md5Hex("hello"));
        assertEquals("5D41402ABC4B2A76B9719D911017C592", Md5Utils.md5HexUpper("hello"));
        assertEquals("bc4b2a76b9719d91", Md5Utils.md5Short16("hello"));
        assertEquals(16, Md5Utils.md5("hello".getBytes(StandardCharsets.UTF_8)).length);
        assertEquals(0, Md5Utils.md5(null).length);
        assertNull(Md5Utils.md5Hex((String) null));
        assertNull(Md5Utils.md5Hex((byte[]) null));
    }

    @Test
    void shouldVerifyMd5AndSaltedMd5() {
        String text = "TPCM-MD5-校验测试";
        String lower = Md5Utils.md5Hex(text);
        String short16 = Md5Utils.md5Short16(text);
        assertTrue(Md5Utils.verify(text, lower));
        assertTrue(Md5Utils.verify(text, lower.toUpperCase()));
        assertTrue(Md5Utils.verify(text, short16));
        assertFalse(Md5Utils.verify(text + "x", lower));
        assertFalse(Md5Utils.verify(null, lower));
        assertFalse(Md5Utils.verify(text, ""));

        String salted = Md5Utils.md5WithSalt(text, "salt_99");
        assertTrue(Md5Utils.verifyWithSalt(text, "salt_99", salted));
        assertFalse(Md5Utils.verifyWithSalt(text, "salt_00", salted));
    }

    @Test
    void shouldComputeStreamAndFileMd5(@TempDir Path tempDir) throws Exception {
        String payload = "大文件流式 MD5 测试内容-".repeat(500);
        String expected = Md5Utils.md5Hex(payload);

        try (ByteArrayInputStream in = new ByteArrayInputStream(payload.getBytes(StandardCharsets.UTF_8))) {
            assertEquals(expected, Md5Utils.md5StreamHex(in));
        }

        Path file = tempDir.resolve("sample.bin");
        Files.writeString(file, payload, StandardCharsets.UTF_8);
        assertEquals(expected, Md5Utils.md5FileHex(file));
        assertThrows(IllegalArgumentException.class, () -> Md5Utils.md5FileHex(tempDir.resolve("missing.bin")));
    }
}
