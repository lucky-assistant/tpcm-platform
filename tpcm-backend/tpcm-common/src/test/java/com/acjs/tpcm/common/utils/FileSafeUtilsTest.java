package com.acjs.tpcm.common.utils;

import com.acjs.tpcm.common.exception.BizException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link FileSafeUtils} 单元测试（防目录穿越、魔数头校验、文件名净化与体积格式化）
 */
class FileSafeUtilsTest {

    @Test
    void shouldGuardAgainstPathTraversal(@TempDir Path tempDir) {
        Path safe = FileSafeUtils.resolveSafePath(tempDir, "2026/12/demo.png");
        assertTrue(safe.startsWith(tempDir.toAbsolutePath().normalize()));

        assertThrows(BizException.class, () -> FileSafeUtils.resolveSafePath(tempDir, "../../etc/passwd"));
        assertThrows(BizException.class, () -> FileSafeUtils.resolveSafePath(tempDir, "a\0b.png"));
        assertThrows(BizException.class, () -> FileSafeUtils.resolveSafePath(tempDir, "/"));
        assertThrows(BizException.class, () -> FileSafeUtils.resolveSafePath(tempDir, "."));
    }

    @Test
    void shouldVerifyExtensionAndMagicBytes() {
        byte[] pngHeader = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
        assertDoesNotThrow(() -> FileSafeUtils.verifyExtensionAndMagic("photo.png", pngHeader, null));

        // 伪造后缀：txt 内容改名 .png 必须拦截
        byte[] fakePng = "hello world".getBytes(StandardCharsets.UTF_8);
        assertThrows(BizException.class, () -> FileSafeUtils.verifyExtensionAndMagic("evil.png", fakePng, null));

        // 禁止不在白名单的脚本后缀
        assertThrows(BizException.class, () -> FileSafeUtils.verifyExtensionAndMagic("shell.jsp", fakePng, null));

        // 文本文件含 <script> 必须拦截
        byte[] xssTxt = "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8);
        assertThrows(BizException.class, () -> FileSafeUtils.verifyExtensionAndMagic("note.txt", xssTxt, null));
    }

    @Test
    void shouldSanitizeFilenameAndFormatSize() {
        assertEquals("pdf", FileSafeUtils.getExtensionLower("/a/b/Report.PDF"));
        assertEquals("a_b_c.txt", FileSafeUtils.sanitizeDisplayFilename("../../a\rb\nc.txt"));
        assertEquals("unnamed_file", FileSafeUtils.sanitizeDisplayFilename("dir/sub/"));
        assertEquals("unnamed_file", FileSafeUtils.sanitizeDisplayFilename("/"));
        assertEquals("512 B", FileSafeUtils.formatReadableSize(512L));
        assertEquals("2.00 KB", FileSafeUtils.formatReadableSize(2048L));
        assertEquals("1.50 MB", FileSafeUtils.formatReadableSize(1536L * 1024L));
    }
}
