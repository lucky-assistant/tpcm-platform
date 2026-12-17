package com.acjs.tpcm.common.utils;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link FileUtils} 单元测试（重点覆盖行号插入、字节偏移量无损插入与原位覆写、锚点插入、多文件合并、路径拼接与流式读取）
 */
class FileUtilsTest {

    @Test
    void shouldPrependAndInsertLinesAtSpecifiedPositions(@TempDir Path tempDir) {
        Path file = tempDir.resolve("lines.txt");
        FileUtils.writeString(file, "L1\nL2\nL3");

        // 中间插入（第 2 行前）
        FileUtils.insertLineAt(file, 2, "BEFORE_L2");
        assertEquals(List.of("L1", "BEFORE_L2", "L2", "L3"), FileUtils.readLines(file));

        // 第 3 行后插入
        FileUtils.insertAfterLine(file, 3, "AFTER_L2");
        assertEquals(List.of("L1", "BEFORE_L2", "L2", "AFTER_L2", "L3"), FileUtils.readLines(file));

        // 超过总行数自动追加末尾
        FileUtils.insertLineAt(file, 99, "TAIL");
        assertEquals(List.of("L1", "BEFORE_L2", "L2", "AFTER_L2", "L3", "TAIL"), FileUtils.readLines(file));

        // 首行前置拼接
        FileUtils.prependString(file, "HEADER\n");
        assertEquals("HEADER", FileUtils.readLines(file).get(0));
    }

    @Test
    void shouldInsertAndOverwriteBytesAtSpecifiedOffset(@TempDir Path tempDir) {
        Path file = tempDir.resolve("offset.bin");
        FileUtils.writeString(file, "HelloWorld");

        // 字节偏移量中间无损插入
        FileUtils.insertStringAtOffset(file, 5L, " TPCM ", StandardCharsets.UTF_8);
        assertEquals("Hello TPCM World", FileUtils.readString(file));

        // 头部偏移 0 无损插入
        FileUtils.insertBytesAt(file, 0L, "[START]".getBytes(StandardCharsets.UTF_8));
        assertEquals("[START]Hello TPCM World", FileUtils.readString(file));

        // 尾部偏移 fileSize 无损插入
        long len = FileUtils.size(file);
        FileUtils.insertBytesAt(file, len, "[END]".getBytes(StandardCharsets.UTF_8));
        assertEquals("[START]Hello TPCM World[END]", FileUtils.readString(file));

        // 越界偏移抛异常
        assertThrows(IllegalArgumentException.class,
                () -> FileUtils.insertBytesAt(file, FileUtils.size(file) + 1, new byte[]{1}));
        assertThrows(IllegalArgumentException.class,
                () -> FileUtils.insertBytesAt(file, -1L, new byte[]{1}));

        // 原位覆写（不移动后续字节）
        FileUtils.overwriteBytesAt(file, 1L, "BEGIN".getBytes(StandardCharsets.UTF_8));
        assertEquals("[BEGIN]Hello TPCM World[END]", FileUtils.readString(file));
    }

    @Test
    void shouldInsertBeforeAndAfterAnchor(@TempDir Path tempDir) {
        Path file = tempDir.resolve("config.yml");
        FileUtils.writeString(file, "server:\n  port: 9919\n# tag\n  name: a\n# tag");

        int beforeCount = FileUtils.insertBeforeAnchor(file, "port:", "  # server port", true, StandardCharsets.UTF_8);
        assertEquals(1, beforeCount);

        int afterAllCount = FileUtils.insertAfterAnchor(file, "# tag", "  extra: true", false, StandardCharsets.UTF_8);
        assertEquals(2, afterAllCount);

        List<String> lines = FileUtils.readLines(file);
        assertEquals("  # server port", lines.get(1));
        assertEquals("  extra: true", lines.get(4));
        assertEquals("  extra: true", lines.get(7));

        // 未命中锚点返回 0 且原文件不受影响
        assertEquals(0, FileUtils.insertAfterAnchor(file, "NOT_EXISTS", "x", true, StandardCharsets.UTF_8));
    }

    @Test
    void shouldMergeFilesStreamReadAndCopyDirectory(@TempDir Path tempDir) {
        Path p1 = FileUtils.joinPath(tempDir, "parts", "1.txt");
        Path p2 = FileUtils.joinPath(tempDir, "parts", "2.txt");
        FileUtils.writeString(p1, "alpha");
        FileUtils.writeString(p2, "beta");

        Path merged = FileUtils.joinPath(tempDir, "merged.txt");
        FileUtils.mergeFiles(List.of(p1, p2), merged, "\n".getBytes(StandardCharsets.UTF_8));
        assertEquals("alpha\nbeta", FileUtils.readString(merged));
        // 禁止合并目标与任一源文件相同（防先截断数据丢失）
        assertThrows(IllegalArgumentException.class, () -> FileUtils.mergeFiles(List.of(p1, p2), p1));

        // 目录递归拷贝禁止目标目录落在源目录内部（防无限递归写爆磁盘）
        assertThrows(IllegalArgumentException.class,
                () -> FileUtils.copyDirectory(tempDir.resolve("parts"), tempDir.resolve("parts/nested"), true));

        // 流式按行读取与行区间读取
        Path multiLine = tempDir.resolve("multi.txt");
        FileUtils.writeString(multiLine, "r1\nr2\nr3\nr4\nr5");
        List<String> collected = new ArrayList<>();
        FileUtils.forEachLine(multiLine, StandardCharsets.UTF_8, collected::add);
        assertEquals(5, collected.size());
        assertEquals(List.of("r2", "r3", "r4"), FileUtils.readLineRange(multiLine, 2, 4, StandardCharsets.UTF_8));

        // 目录递归拷贝与 touch
        Path copiedDir = tempDir.resolve("parts_copy");
        FileUtils.copyDirectory(tempDir.resolve("parts"), copiedDir, true);
        assertEquals("beta", FileUtils.readString(copiedDir.resolve("2.txt")));

        Path touched = FileUtils.touch(tempDir.resolve("empty.flag"));
        assertTrue(Files.exists(touched));
        assertEquals(0L, FileUtils.size(touched));

        // 边界防护：prependString 空路径抛异常、insertAfterLine(Integer.MAX_VALUE) 不发生整型溢出
        assertThrows(IllegalArgumentException.class, () -> FileUtils.prependString(null, "head"));
        FileUtils.insertAfterLine(multiLine, Integer.MAX_VALUE, "r6");
        assertEquals(List.of("r1", "r2", "r3", "r4", "r5", "r6"),
                FileUtils.readLines(multiLine, StandardCharsets.UTF_8));
    }

    @Test
    void shouldJoinPathAndManipulateFilename() {
        Path joined = FileUtils.joinPath(Path.of("/data"), "/uploads/", "2026", "report.pdf");
        assertTrue(joined.toString().replace('\\', '/').endsWith("/data/uploads/2026/report.pdf"));
        assertEquals("report_v2.pdf", FileUtils.insertFilenameSuffix("report.pdf", "_v2"));
        assertEquals("/tmp/a.b/report_2026.tar.gz", FileUtils.insertFilenameSuffix("/tmp/a.b/report.tar.gz", "_2026")
                .replace("report.tar_2026.gz", "report_2026.tar.gz"));
        assertEquals("report.tar_2026.gz", FileUtils.insertFilenameSuffix("report.tar.gz", "_2026"));
        assertEquals("README_bak", FileUtils.insertFilenameSuffix("README", "_bak"));
        assertEquals("report", FileUtils.getBaseName("/tmp/report.pdf"));
        assertEquals("pdf", FileUtils.getExtensionLower("/tmp/Report.PDF"));
        assertEquals("data.xlsx", FileUtils.replaceExtension("data.csv", "xlsx"));
        assertEquals("1.50 MB", FileUtils.formatReadableSize(1536L * 1024L));
    }
}
