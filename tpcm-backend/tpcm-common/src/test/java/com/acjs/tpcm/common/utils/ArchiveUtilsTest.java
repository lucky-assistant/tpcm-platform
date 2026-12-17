package com.acjs.tpcm.common.utils;

import com.acjs.tpcm.common.exception.BizException;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link ArchiveUtils} 单元测试（多格式归档、内存 GZIP、防 Zip Slip 与防压缩炸弹）
 */
class ArchiveUtilsTest {

    @Test
    void shouldArchiveAndExtractZipTarTarGzAndMultiFiles(@TempDir Path tempDir) {
        Path srcDir = tempDir.resolve("src");
        FileUtils.writeString(srcDir.resolve("a.txt"), "AAA");
        FileUtils.writeString(srcDir.resolve("sub/b.txt"), "BBB");
        FileUtils.ensureDirectory(srcDir.resolve("empty_dir"));

        Path zipFile = tempDir.resolve("test.zip");
        Path tarGzFile = tempDir.resolve("test.tar.gz");
        ArchiveUtils.zip(srcDir, zipFile);
        ArchiveUtils.tarGz(srcDir, tarGzFile);

        // 禁止将输出压缩包放在待打包源目录内部（防自包含死循环）
        assertThrows(IllegalArgumentException.class,
                () -> ArchiveUtils.zip(srcDir, srcDir.resolve("self.zip")));

        Path zipOut = tempDir.resolve("zip_out");
        ArchiveUtils.extract(zipFile, zipOut);
        assertEquals("AAA", FileUtils.readString(zipOut.resolve("a.txt")));
        assertEquals("BBB", FileUtils.readString(zipOut.resolve("sub/b.txt")));
        assertTrue(Files.isDirectory(zipOut.resolve("empty_dir")));

        Path tarGzOut = tempDir.resolve("targz_out");
        ArchiveUtils.extract(tarGzFile, tarGzOut);
        assertEquals("BBB", FileUtils.readString(tarGzOut.resolve("sub/b.txt")));
        assertTrue(Files.isDirectory(tarGzOut.resolve("empty_dir")));

        // 多文件直接打包
        Path multiZip = tempDir.resolve("multi.zip");
        ArchiveUtils.zipFiles(List.of(srcDir.resolve("a.txt"), srcDir.resolve("sub/b.txt")), multiZip);
        Path multiOut = tempDir.resolve("multi_out");
        ArchiveUtils.unzip(multiZip, multiOut);
        assertEquals("AAA", FileUtils.readString(multiOut.resolve("a.txt")));
        assertEquals("BBB", FileUtils.readString(multiOut.resolve("b.txt")));
    }

    @Test
    void shouldCompressAndDecompressInMemoryGzipWithLimit() {
        byte[] raw = "TPCM 内存 GZIP 压缩测试数据-".repeat(100).getBytes(StandardCharsets.UTF_8);
        byte[] gz = ArchiveUtils.gzipBytes(raw);
        assertTrue(gz.length < raw.length);
        assertArrayEquals(raw, ArchiveUtils.ungzipBytes(gz, 1024 * 1024));

        // 超过解压上限必须触发防压缩炸弹拦截
        assertThrows(BizException.class, () -> ArchiveUtils.ungzipBytes(gz, 50L));
    }

    @Test
    void shouldBlockZipSlipTraversal(@TempDir Path tempDir) throws Exception {
        Path maliciousZip = tempDir.resolve("evil.zip");
        try (ZipArchiveOutputStream zos = new ZipArchiveOutputStream(Files.newOutputStream(maliciousZip))) {
            ZipArchiveEntry entry = new ZipArchiveEntry("../../escape.txt");
            zos.putArchiveEntry(entry);
            zos.write("evil".getBytes(StandardCharsets.UTF_8));
            zos.closeArchiveEntry();
            zos.finish();
        }
        Path destDir = tempDir.resolve("safe_out");
        assertThrows(BizException.class, () -> ArchiveUtils.unzip(maliciousZip, destDir));
    }

    @Test
    void shouldRejectSelfOverwriteDuplicateZipEntriesAndCleanupFailedUngzip(@TempDir Path tempDir) {
        Path singleFile = tempDir.resolve("origin.txt");
        FileUtils.writeString(singleFile, "DO_NOT_DESTROY");

        // 禁止将单文件原地归档覆盖自身
        assertThrows(IllegalArgumentException.class, () -> ArchiveUtils.zip(singleFile, singleFile));
        assertThrows(IllegalArgumentException.class, () -> ArchiveUtils.gzip(singleFile, singleFile));
        assertEquals("DO_NOT_DESTROY", FileUtils.readString(singleFile));

        // 禁止多文件打包出现重名条目
        Path dupA = tempDir.resolve("d1/same.txt");
        Path dupB = tempDir.resolve("d2/same.txt");
        FileUtils.writeString(dupA, "1");
        FileUtils.writeString(dupB, "2");
        assertThrows(IllegalArgumentException.class,
                () -> ArchiveUtils.zipFiles(List.of(dupA, dupB), tempDir.resolve("dup.zip")));

        // ungzip 超出解压上限时必须清理半成品目标文件
        Path largeSrc = tempDir.resolve("large.txt");
        FileUtils.writeString(largeSrc, "X".repeat(2048));
        Path gz = tempDir.resolve("large.txt.gz");
        ArchiveUtils.gzip(largeSrc, gz);
        Path partialTarget = tempDir.resolve("out_bomb.txt");
        assertThrows(BizException.class, () -> ArchiveUtils.ungzip(gz, partialTarget, 100L));
        assertFalse(Files.exists(partialTarget), "ungzip 超限中止后不得残留半成品文件");
    }
}
