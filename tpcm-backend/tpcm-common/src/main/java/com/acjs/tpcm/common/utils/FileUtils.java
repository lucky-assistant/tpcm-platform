package com.acjs.tpcm.common.utils;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * 纯 JDK NIO 全场景文件操作工具类（零 Spring / 零 Servlet 依赖）
 * <p>
 * 能力覆盖：
 * 1. 基础读写：整文件文本/行/字节读写、流式按行消费 {@link #forEachLine}（防 OOM）、指定行区间读取 {@link #readLineRange}；
 * 2. 指定位置拼接与修改：
 *    - 文本按行号前置/插入（{@link #prependString}、{@link #insertLineAt}、{@link #insertLinesAt}、{@link #insertAfterLine}）；
 *    - 文本按关键词锚点前/后插入（{@link #insertBeforeAnchor}、{@link #insertAfterAnchor}）；
 *    - 二进制/文本按字节偏移量无损插入（{@link #insertBytesAt}、{@link #insertStringAtOffset}）与原位覆写（{@link #overwriteBytesAt}）；
 * 3. 多文件合并与目录操作：多文件流式顺序合并 {@link #mergeFiles}、单文件与目录递归复制、移动、递归删除、文件列举与空文件创建；
 * 4. 路径与文件名拼接：跨平台多段路径拼接 {@link #joinPath}、扩展名前插后缀 {@link #insertFilenameSuffix}、主文件名与扩展名处理。
 * </p>
 * <p>
 * 涉及“插行/按偏移量无损插入/锚点插入”的原位修改操作均采用【同目录临时文件流式写出 + 原子替换】策略，
 * 既避免大文件整块读入内存引发 OOM，又防止中途异常导致原文件截断损坏。
 * </p>
 */
public final class FileUtils {

    private static final int BUFFER_SIZE = 8192;
    private static final long KB = 1024L;
    private static final long MB = KB * 1024L;
    private static final long GB = MB * 1024L;

    private FileUtils() {
    }

    // ========================================================================
    // 一、 目录保障、空文件创建与文件信息
    // ========================================================================

    /**
     * 确保目标目录存在（不存在则自动级联创建）
     */
    public static Path ensureDirectory(Path dir) {
        if (dir == null) {
            throw new IllegalArgumentException("目录路径不能为空");
        }
        try {
            return Files.createDirectories(dir);
        } catch (IOException e) {
            throw new UncheckedIOException("创建目录失败: " + dir, e);
        }
    }

    /**
     * 确保文件的父级目录存在
     */
    public static Path ensureParentDir(Path file) {
        if (file == null) {
            throw new IllegalArgumentException("文件路径不能为空");
        }
        Path parent = file.toAbsolutePath().normalize().getParent();
        if (parent != null) {
            ensureDirectory(parent);
        }
        return file;
    }

    /**
     * 创建空文件（若文件已存在则仅更新其最后修改时间，语义同 Unix touch）
     */
    public static Path touch(Path file) {
        ensureParentDir(file);
        try {
            if (!Files.exists(file)) {
                Files.createFile(file);
            } else {
                Files.setLastModifiedTime(file, FileTime.from(Instant.now()));
            }
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException("创建或更新文件时间戳失败: " + file, e);
        }
    }

    /**
     * 获取文件大小（字节）；文件不存在返回 0
     */
    public static long size(Path file) {
        if (file == null || !Files.exists(file)) {
            return 0L;
        }
        try {
            return Files.size(file);
        } catch (IOException e) {
            throw new UncheckedIOException("获取文件大小失败: " + file, e);
        }
    }

    /**
     * 线程安全的文件字节大小可读格式化（使用 {@link String#format} 替代非线程安全的静态 DecimalFormat）
     */
    public static String formatReadableSize(long sizeBytes) {
        if (sizeBytes < 0) {
            return "0 B";
        }
        if (sizeBytes >= GB) {
            return String.format(Locale.ROOT, "%.2f GB", (double) sizeBytes / GB);
        }
        if (sizeBytes >= MB) {
            return String.format(Locale.ROOT, "%.2f MB", (double) sizeBytes / MB);
        }
        if (sizeBytes >= KB) {
            return String.format(Locale.ROOT, "%.2f KB", (double) sizeBytes / KB);
        }
        return sizeBytes + " B";
    }

    // ========================================================================
    // 二、 基础文本、字节与流式按行读取
    // ========================================================================

    public static String readString(Path file) {
        return readString(file, StandardCharsets.UTF_8);
    }

    public static String readString(Path file, Charset charset) {
        try {
            return Files.readString(file, resolveCharset(charset));
        } catch (IOException e) {
            throw new UncheckedIOException("读取文本文件失败: " + file, e);
        }
    }

    public static List<String> readLines(Path file) {
        return readLines(file, StandardCharsets.UTF_8);
    }

    public static List<String> readLines(Path file, Charset charset) {
        try {
            return Files.readAllLines(file, resolveCharset(charset));
        } catch (IOException e) {
            throw new UncheckedIOException("按行读取文件失败: " + file, e);
        }
    }

    /**
     * 流式逐行读取大文件并交由回调消费（恒定内存开销，防止大文件 {@link #readLines} 触发 OOM）
     *
     * @param file         目标文件
     * @param charset      字符集（传 null 默认 UTF-8）
     * @param lineConsumer 单行内容消费函数
     */
    public static void forEachLine(Path file, Charset charset, Consumer<String> lineConsumer) {
        Objects.requireNonNull(lineConsumer, "行消费回调不能为空");
        try (BufferedReader reader = Files.newBufferedReader(file, resolveCharset(charset))) {
            String line;
            while ((line = reader.readLine()) != null) {
                lineConsumer.accept(line);
            }
        } catch (IOException e) {
            throw new UncheckedIOException("流式按行读取文件失败: " + file, e);
        }
    }

    /**
     * 读取文件指定行区间内容（1-based 闭区间 [startLine, endLine]）
     *
     * @param file      目标文件
     * @param startLine 起始行号（从 1 开始，小于 1 自动修正为 1）
     * @param endLine   结束行号（包含；小于 startLine 返回空列表）
     * @param charset   字符集（传 null 默认 UTF-8）
     * @return 指定区间内的文本行列表
     */
    public static List<String> readLineRange(Path file, int startLine, int endLine, Charset charset) {
        int safeStart = Math.max(1, startLine);
        if (endLine < safeStart) {
            return Collections.emptyList();
        }
        List<String> result = new ArrayList<>();
        try (BufferedReader reader = Files.newBufferedReader(file, resolveCharset(charset))) {
            String line;
            int current = 0;
            while ((line = reader.readLine()) != null) {
                current++;
                if (current >= safeStart && current <= endLine) {
                    result.add(line);
                }
                if (current >= endLine) {
                    break;
                }
            }
            return result;
        } catch (IOException e) {
            throw new UncheckedIOException("按行区间读取文件失败: " + file, e);
        }
    }

    public static byte[] readBytes(Path file) {
        try {
            return Files.readAllBytes(file);
        } catch (IOException e) {
            throw new UncheckedIOException("读取文件字节失败: " + file, e);
        }
    }

    // ========================================================================
    // 三、 基础覆盖写入与末尾追加
    // ========================================================================

    public static Path writeString(Path file, String content) {
        return writeString(file, content, StandardCharsets.UTF_8, false);
    }

    public static Path appendString(Path file, String content) {
        return writeString(file, content, StandardCharsets.UTF_8, true);
    }

    public static Path writeString(Path file, String content, Charset charset, boolean append) {
        ensureParentDir(file);
        Charset cs = resolveCharset(charset);
        try {
            if (append) {
                return Files.writeString(file, content == null ? "" : content, cs,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
            }
            return Files.writeString(file, content == null ? "" : content, cs,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        } catch (IOException e) {
            throw new UncheckedIOException("写入文本文件失败: " + file, e);
        }
    }

    public static Path writeBytes(Path file, byte[] bytes) {
        ensureParentDir(file);
        try {
            return Files.write(file, bytes == null ? new byte[0] : bytes);
        } catch (IOException e) {
            throw new UncheckedIOException("写入字节文件失败: " + file, e);
        }
    }

    // ========================================================================
    // 四、 指定位置拼接：按行号前置 / 插入、按锚点前后插入
    // ========================================================================

    /**
     * 在文件最开头前置拼接字符串（UTF-8）
     *
     * @param file    目标文件（不存在时自动创建并写入）
     * @param content 待前置拼接的文本内容
     */
    public static Path prependString(Path file, String content) {
        return prependString(file, content, StandardCharsets.UTF_8);
    }

    /**
     * 在文件最开头前置拼接字符串（流式临时文件原子替换，大文件不 OOM）
     */
    public static Path prependString(Path file, String content, Charset charset) {
        if (file == null) {
            throw new IllegalArgumentException("文件路径不能为空");
        }
        byte[] prefix = (content == null ? "" : content).getBytes(resolveCharset(charset));
        if (!Files.exists(file)) {
            return writeBytes(file, prefix);
        }
        return insertBytesAt(file, 0L, prefix);
    }

    /**
     * 在指定行号之前插入单行文本（1-based 行号，UTF-8）
     * <p>
     * 规则：{@code lineNumber <= 1} 插在首行之前；大于文件现有总行数则追加在文件末尾。
     * </p>
     */
    public static Path insertLineAt(Path file, int lineNumber, String lineContent) {
        return insertLinesAt(file, lineNumber, Collections.singletonList(lineContent == null ? "" : lineContent),
                StandardCharsets.UTF_8);
    }

    /**
     * 在指定行号之前插入单行文本（1-based 行号，自定义字符集）
     */
    public static Path insertLineAt(Path file, int lineNumber, String lineContent, Charset charset) {
        return insertLinesAt(file, lineNumber, Collections.singletonList(lineContent == null ? "" : lineContent),
                charset);
    }

    /**
     * 在指定行号之后插入单行文本（1-based 行号，UTF-8）
     */
    public static Path insertAfterLine(Path file, int lineNumber, String lineContent) {
        return insertAfterLine(file, lineNumber, lineContent, StandardCharsets.UTF_8);
    }

    /**
     * 在指定行号之后插入单行文本（1-based 行号，自定义字符集）
     */
    public static Path insertAfterLine(Path file, int lineNumber, String lineContent, Charset charset) {
        int targetBefore = (lineNumber >= Integer.MAX_VALUE) ? Integer.MAX_VALUE : Math.max(1, lineNumber + 1);
        return insertLinesAt(file, targetBefore, Collections.singletonList(lineContent == null ? "" : lineContent),
                charset);
    }

    /**
     * 在指定行号之前批量插入多行文本（1-based 行号，流式写出 + 原子替换）
     *
     * @param file       目标文本文件（若不存在则直接创建并写入待插入行）
     * @param lineNumber 1-based 目标行号；{@code <= 1} 插在首行前，超过总行数则追加至末尾
     * @param newLines   待插入的行列表
     * @param charset    字符集（传 null 默认 UTF-8）
     * @return 目标文件路径
     */
    public static Path insertLinesAt(Path file, int lineNumber, List<String> newLines, Charset charset) {
        ensureParentDir(file);
        if (newLines == null || newLines.isEmpty()) {
            return file;
        }
        Charset cs = resolveCharset(charset);
        String lineSep = System.lineSeparator();
        if (!Files.exists(file)) {
            try (BufferedWriter writer = Files.newBufferedWriter(file, cs,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)) {
                writeLinesWithSeparator(writer, newLines, lineSep, false);
            } catch (IOException e) {
                throw new UncheckedIOException("创建并写入新行失败: " + file, e);
            }
            return file;
        }

        int insertBefore = Math.max(1, lineNumber);
        Path tempFile = createSiblingTempFile(file);
        boolean replaced = false;
        try {
            try (BufferedReader reader = Files.newBufferedReader(file, cs);
                 BufferedWriter writer = Files.newBufferedWriter(tempFile, cs, StandardOpenOption.TRUNCATE_EXISTING)) {
                int currentLine = 0;
                boolean inserted = false;
                boolean hasWrittenAny = false;
                String existingLine;
                while ((existingLine = reader.readLine()) != null) {
                    currentLine++;
                    if (!inserted && currentLine == insertBefore) {
                        hasWrittenAny = writeLinesWithSeparator(writer, newLines, lineSep, hasWrittenAny);
                        inserted = true;
                    }
                    if (hasWrittenAny) {
                        writer.write(lineSep);
                    }
                    writer.write(existingLine);
                    hasWrittenAny = true;
                }
                if (!inserted) {
                    writeLinesWithSeparator(writer, newLines, lineSep, hasWrittenAny);
                }
            }
            replaceFileSafely(tempFile, file);
            replaced = true;
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException("按行号插入文件内容失败: " + file, e);
        } finally {
            if (!replaced) {
                deleteQuietly(tempFile);
            }
        }
    }

    /**
     * 在命中指定锚点（关键词）的行之前插入一行内容（常用于修改配置文件/代码模板）
     *
     * @param file      目标文本文件
     * @param anchor    行内包含的锚点关键词（不能为空）
     * @param content   待插入的行内容
     * @param onlyFirst true 表示仅在首个命中行前插入；false 表示在全部命中行前插入
     * @param charset   字符集（传 null 默认 UTF-8）
     * @return 实际插入的次数（未命中锚点返回 0，原文件保持不变）
     */
    public static int insertBeforeAnchor(Path file, String anchor, String content, boolean onlyFirst, Charset charset) {
        return insertAroundAnchor(file, anchor, content, true, onlyFirst, charset);
    }

    /**
     * 在命中指定锚点（关键词）的行之后插入一行内容
     *
     * @param file      目标文本文件
     * @param anchor    行内包含的锚点关键词（不能为空）
     * @param content   待插入的行内容
     * @param onlyFirst true 表示仅在首个命中行后插入；false 表示在全部命中行后插入
     * @param charset   字符集（传 null 默认 UTF-8）
     * @return 实际插入的次数（未命中锚点返回 0，原文件保持不变）
     */
    public static int insertAfterAnchor(Path file, String anchor, String content, boolean onlyFirst, Charset charset) {
        return insertAroundAnchor(file, anchor, content, false, onlyFirst, charset);
    }

    private static int insertAroundAnchor(
            Path file, String anchor, String content, boolean before, boolean onlyFirst, Charset charset) {
        if (file == null || !Files.isRegularFile(file)) {
            throw new IllegalArgumentException("目标文件不存在: " + file);
        }
        if (anchor == null || anchor.isEmpty()) {
            throw new IllegalArgumentException("锚点关键词不能为空");
        }
        Charset cs = resolveCharset(charset);
        String lineSep = System.lineSeparator();
        String safeContent = (content == null) ? "" : content;
        Path tempFile = createSiblingTempFile(file);
        int matchCount = 0;
        boolean replaced = false;
        try {
            try (BufferedReader reader = Files.newBufferedReader(file, cs);
                 BufferedWriter writer = Files.newBufferedWriter(tempFile, cs, StandardOpenOption.TRUNCATE_EXISTING)) {
                boolean hasWrittenAny = false;
                String line;
                while ((line = reader.readLine()) != null) {
                    boolean matched = line.contains(anchor) && (!onlyFirst || matchCount == 0);
                    if (matched && before) {
                        if (hasWrittenAny) {
                            writer.write(lineSep);
                        }
                        writer.write(safeContent);
                        hasWrittenAny = true;
                        matchCount++;
                    }
                    if (hasWrittenAny) {
                        writer.write(lineSep);
                    }
                    writer.write(line);
                    hasWrittenAny = true;
                    if (matched && !before) {
                        writer.write(lineSep);
                        writer.write(safeContent);
                        matchCount++;
                    }
                }
            }
            if (matchCount > 0) {
                replaceFileSafely(tempFile, file);
                replaced = true;
            }
            return matchCount;
        } catch (IOException e) {
            throw new UncheckedIOException("按锚点插入文件内容失败: " + file, e);
        } finally {
            if (!replaced) {
                deleteQuietly(tempFile);
            }
        }
    }

    // ========================================================================
    // 五、 指定位置拼接：按字节偏移量无损插入与原位覆写
    // ========================================================================

    /**
     * 在指定字节偏移量处【无损插入】字节数组（原 {@code byteOffset} 及之后的内容自动顺移）
     * <p>
     * 采用 {@link FileChannel#transferTo} 流式分段拷贝至同目录临时文件再原子替换，大文件插入无内存堆积风险。
     * </p>
     *
     * @param file       目标文件（必须已存在；若需新建请用 {@link #writeBytes}）
     * @param byteOffset 插入起始字节位置（0 表示文件最开头，{@code fileSize} 表示文件末尾）
     * @param data       待插入的字节数组
     * @return 目标文件路径
     */
    public static Path insertBytesAt(Path file, long byteOffset, byte[] data) {
        if (file == null || !Files.isRegularFile(file)) {
            throw new IllegalArgumentException("目标文件不存在: " + file);
        }
        if (data == null || data.length == 0) {
            return file;
        }
        long fileSize = size(file);
        if (byteOffset < 0 || byteOffset > fileSize) {
            throw new IllegalArgumentException(
                    "字节偏移量越界: byteOffset=" + byteOffset + ", 当前文件大小=" + fileSize);
        }

        Path tempFile = createSiblingTempFile(file);
        boolean replaced = false;
        try {
            try (FileChannel src = FileChannel.open(file, StandardOpenOption.READ);
                 FileChannel dst = FileChannel.open(tempFile,
                         StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                // 1. 拷贝 [0, byteOffset) 前半段
                transferFully(src, dst, 0L, byteOffset);
                // 2. 写入待插入数据
                ByteBuffer insertBuf = ByteBuffer.wrap(data);
                while (insertBuf.hasRemaining()) {
                    dst.write(insertBuf);
                }
                // 3. 拷贝 [byteOffset, fileSize) 后半段
                transferFully(src, dst, byteOffset, fileSize - byteOffset);
            }
            replaceFileSafely(tempFile, file);
            replaced = true;
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException("按字节偏移量插入数据失败: " + file, e);
        } finally {
            if (!replaced) {
                deleteQuietly(tempFile);
            }
        }
    }

    /**
     * 在指定字节偏移量处【无损插入】文本字符串
     *
     * @param file       目标文件
     * @param byteOffset 插入起始字节偏移量（0 ~ fileSize）
     * @param content    待插入字符串
     * @param charset    编码字符集（传 null 默认 UTF-8）
     */
    public static Path insertStringAtOffset(Path file, long byteOffset, String content, Charset charset) {
        if (content == null || content.isEmpty()) {
            return file;
        }
        return insertBytesAt(file, byteOffset, content.getBytes(resolveCharset(charset)));
    }

    /**
     * 在指定字节偏移量处【原位覆写】字节数组（不顺移后续字节；若写入超出原文件长度则自动扩展）
     *
     * @param file       目标文件（不存在时自动创建）
     * @param byteOffset 覆写起始字节偏移量（必须 >= 0）
     * @param data       待覆写的字节数组
     * @return 目标文件路径
     */
    public static Path overwriteBytesAt(Path file, long byteOffset, byte[] data) {
        if (file == null) {
            throw new IllegalArgumentException("文件路径不能为空");
        }
        if (byteOffset < 0) {
            throw new IllegalArgumentException("字节偏移量不能为负数: " + byteOffset);
        }
        if (data == null || data.length == 0) {
            return file;
        }
        ensureParentDir(file);
        try (RandomAccessFile raf = new RandomAccessFile(file.toFile(), "rw")) {
            raf.seek(byteOffset);
            raf.write(data);
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException("按字节偏移量覆写文件失败: " + file, e);
        }
    }

    // ========================================================================
    // 六、 多文件流式顺序合并与目录操作
    // ========================================================================

    /**
     * 将多个源文件按顺序流式拼接合并为一个目标文件（适用于大文件分片合并，恒定 8KB 缓冲防 OOM）
     *
     * @param sourceFiles 待合并的源文件有序列表
     * @param targetFile  输出目标文件（存在则覆盖）
     * @return 合并后的目标文件路径
     */
    public static Path mergeFiles(List<Path> sourceFiles, Path targetFile) {
        return mergeFiles(sourceFiles, targetFile, null);
    }

    /**
     * 将多个源文件按顺序流式拼接合并为一个目标文件（支持在相邻文件之间插入分隔字节，如换行符）
     *
     * @param sourceFiles 待合并的源文件有序列表
     * @param targetFile  输出目标文件（存在则覆盖）
     * @param separator   相邻文件间的可选分隔字节（传 null 表示直接无缝拼接）
     * @return 合并后的目标文件路径
     */
    public static Path mergeFiles(List<Path> sourceFiles, Path targetFile, byte[] separator) {
        if (sourceFiles == null || sourceFiles.isEmpty()) {
            throw new IllegalArgumentException("待合并的源文件列表不能为空");
        }
        if (targetFile == null) {
            throw new IllegalArgumentException("合并目标文件路径不能为空");
        }
        Path normalizedTarget = targetFile.toAbsolutePath().normalize();
        for (Path src : sourceFiles) {
            if (src == null || !Files.isRegularFile(src)) {
                throw new IllegalArgumentException("待合并的源文件不存在: " + src);
            }
            if (src.toAbsolutePath().normalize().equals(normalizedTarget)) {
                throw new IllegalArgumentException("合并目标文件不能与源文件相同，防止先截断导致数据丢失: " + targetFile);
            }
        }
        ensureParentDir(normalizedTarget);
        byte[] buffer = new byte[BUFFER_SIZE];
        try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(normalizedTarget,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING))) {
            for (int i = 0; i < sourceFiles.size(); i++) {
                Path src = sourceFiles.get(i);
                if (i > 0 && separator != null && separator.length > 0) {
                    out.write(separator);
                }
                try (InputStream in = new BufferedInputStream(Files.newInputStream(src))) {
                    int read;
                    while ((read = in.read(buffer)) != -1) {
                        out.write(buffer, 0, read);
                    }
                }
            }
            return targetFile;
        } catch (IOException e) {
            throw new UncheckedIOException("流式合并文件失败: " + targetFile, e);
        }
    }

    public static Path copy(Path source, Path target, boolean overwrite) {
        ensureParentDir(target);
        try {
            if (overwrite) {
                return Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return Files.copy(source, target);
        } catch (IOException e) {
            throw new UncheckedIOException("复制文件失败: " + source + " -> " + target, e);
        }
    }

    /**
     * 递归复制整个目录（含子目录与所有文件）
     *
     * @param sourceDir 源目录
     * @param targetDir 目标目录
     * @param overwrite 目标文件已存在时是否覆盖
     * @return 目标目录路径
     */
    public static Path copyDirectory(Path sourceDir, Path targetDir, boolean overwrite) {
        if (sourceDir == null || !Files.isDirectory(sourceDir)) {
            throw new IllegalArgumentException("源目录不存在: " + sourceDir);
        }
        if (targetDir == null) {
            throw new IllegalArgumentException("目标目录路径不能为空");
        }
        Path normalizedSource = sourceDir.toAbsolutePath().normalize();
        Path normalizedTarget = targetDir.toAbsolutePath().normalize();
        if (normalizedTarget.startsWith(normalizedSource)) {
            throw new IllegalArgumentException("目标目录不能与源目录相同或位于源目录内部，防止无限递归复制");
        }
        ensureDirectory(normalizedTarget);
        try {
            Files.walkFileTree(normalizedSource, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                    Path rel = normalizedSource.relativize(dir);
                    Files.createDirectories(normalizedTarget.resolve(rel));
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Path dest = normalizedTarget.resolve(normalizedSource.relativize(file));
                    if (overwrite) {
                        Files.copy(file, dest, StandardCopyOption.REPLACE_EXISTING);
                    } else {
                        Files.copy(file, dest);
                    }
                    return FileVisitResult.CONTINUE;
                }
            });
            return targetDir;
        } catch (IOException e) {
            throw new UncheckedIOException("递归复制目录失败: " + sourceDir + " -> " + targetDir, e);
        }
    }

    public static Path move(Path source, Path target, boolean overwrite) {
        ensureParentDir(target);
        try {
            if (overwrite) {
                return Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return Files.move(source, target);
        } catch (IOException e) {
            throw new UncheckedIOException("移动文件失败: " + source + " -> " + target, e);
        }
    }

    /**
     * 安静删除单个文件（不存在或失败返回 false，不抛异常）
     */
    public static boolean deleteQuietly(Path path) {
        if (path == null) {
            return false;
        }
        try {
            return Files.deleteIfExists(path);
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * 递归删除文件或非空目录
     */
    public static void deleteRecursively(Path root) {
        if (root == null || !Files.exists(root)) {
            return;
        }
        try {
            Files.walkFileTree(root, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                    if (exc != null) {
                        throw exc;
                    }
                    Files.deleteIfExists(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            throw new UncheckedIOException("递归删除路径失败: " + root, e);
        }
    }

    /**
     * 列出指定目录下的直接文件列表（可选递归）
     */
    public static List<Path> listFiles(Path dir, boolean recursive) {
        if (dir == null || !Files.exists(dir) || !Files.isDirectory(dir)) {
            return Collections.emptyList();
        }
        try (Stream<Path> stream = recursive ? Files.walk(dir) : Files.list(dir)) {
            return stream.filter(Files::isRegularFile).toList();
        } catch (IOException e) {
            throw new UncheckedIOException("列举目录文件失败: " + dir, e);
        }
    }

    // ========================================================================
    // 七、 路径多段拼接与文件名拆解/扩展名前拼接
    // ========================================================================

    /**
     * 跨平台多段路径拼接（自动忽略空白段并清理多余前导斜杠，最后归一化）
     *
     * @param base     基准路径
     * @param segments 依次拼接的子路径段
     * @return 拼接并归一化后的 Path
     */
    public static Path joinPath(Path base, String... segments) {
        if (base == null) {
            throw new IllegalArgumentException("基准路径不能为空");
        }
        Path current = base;
        if (segments != null) {
            for (String seg : segments) {
                if (seg == null || seg.isBlank()) {
                    continue;
                }
                String clean = seg.trim().replace('\\', '/').replaceFirst("^/+", "");
                if (!clean.isEmpty()) {
                    current = current.resolve(clean);
                }
            }
        }
        return current.normalize();
    }

    /**
     * 在文件名的扩展名之前拼接后缀标识（例如 {@code report.pdf} + {@code _v2} -> {@code report_v2.pdf}）
     *
     * @param filename 原始文件名或路径字符串
     * @param suffix   待插入的标识（为 null 或空时原样返回）
     * @return 拼接后的文件名
     */
    public static String insertFilenameSuffix(String filename, String suffix) {
        if (filename == null || filename.isBlank() || suffix == null || suffix.isEmpty()) {
            return filename;
        }
        int lastSlash = Math.max(filename.lastIndexOf('/'), filename.lastIndexOf('\\'));
        int dotIdx = filename.lastIndexOf('.');
        if (dotIdx <= lastSlash + 1) {
            return filename + suffix;
        }
        return filename.substring(0, dotIdx) + suffix + filename.substring(dotIdx);
    }

    /**
     * 提取不含目录和扩展名的主文件名（例如 {@code /tmp/report.2026.pdf} -> {@code report.2026}）
     */
    public static String getBaseName(String filename) {
        if (filename == null || filename.isBlank()) {
            return "";
        }
        String normalized = filename.replace('\\', '/');
        int slashIdx = normalized.lastIndexOf('/');
        String justName = (slashIdx >= 0) ? normalized.substring(slashIdx + 1) : normalized;
        int dotIdx = justName.lastIndexOf('.');
        if (dotIdx <= 0) {
            return justName;
        }
        return justName.substring(0, dotIdx);
    }

    /**
     * 安全提取文件小写扩展名（不含点号；无扩展名或以点结尾返回空串）
     */
    public static String getExtensionLower(String filename) {
        if (filename == null || filename.isBlank()) {
            return "";
        }
        String justName = filename.replace('\\', '/');
        int slashIdx = justName.lastIndexOf('/');
        if (slashIdx >= 0) {
            justName = justName.substring(slashIdx + 1);
        }
        int dotIdx = justName.lastIndexOf('.');
        if (dotIdx <= 0 || dotIdx == justName.length() - 1) {
            return "";
        }
        return justName.substring(dotIdx + 1).toLowerCase(Locale.ROOT);
    }

    /**
     * 替换文件扩展名（例如 {@code data.csv} -> {@code data.xlsx}）
     */
    public static String replaceExtension(String filename, String newExt) {
        if (filename == null || filename.isBlank()) {
            return filename;
        }
        String cleanExt = (newExt == null) ? "" : newExt.trim().replaceFirst("^\\.+", "");
        int lastSlash = Math.max(filename.lastIndexOf('/'), filename.lastIndexOf('\\'));
        int dotIdx = filename.lastIndexOf('.');
        String withoutExt = (dotIdx > lastSlash + 1) ? filename.substring(0, dotIdx) : filename;
        return cleanExt.isEmpty() ? withoutExt : withoutExt + "." + cleanExt;
    }

    // ========================================================================
    // 八、 内部安全流式辅助方法
    // ========================================================================

    private static Charset resolveCharset(Charset charset) {
        return charset == null ? StandardCharsets.UTF_8 : charset;
    }

    private static boolean writeLinesWithSeparator(
            BufferedWriter writer, List<String> lines, String lineSep, boolean hasWrittenAny) throws IOException {
        boolean written = hasWrittenAny;
        for (String line : lines) {
            if (written) {
                writer.write(lineSep);
            }
            writer.write(line == null ? "" : line);
            written = true;
        }
        return written;
    }

    private static void transferFully(FileChannel src, FileChannel dst, long startPos, long count) throws IOException {
        long position = startPos;
        long remaining = count;
        while (remaining > 0) {
            long transferred = src.transferTo(position, remaining, dst);
            if (transferred <= 0) {
                throw new IOException("文件通道零拷贝提前中断，剩余未传输字节数: " + remaining);
            }
            position += transferred;
            remaining -= transferred;
        }
    }

    private static Path createSiblingTempFile(Path target) {
        Path absTarget = target.toAbsolutePath().normalize();
        Path parent = absTarget.getParent();
        ensureDirectory(parent);
        try {
            return Files.createTempFile(parent, ".ks_tmp_", ".part");
        } catch (IOException e) {
            throw new UncheckedIOException("创建同目录临时文件失败: " + parent, e);
        }
    }

    private static void replaceFileSafely(Path tempFile, Path targetFile) throws IOException {
        try {
            Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tempFile, targetFile, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * 完整用法演示示例（使用系统临时目录运行完毕自动清理，离线可直接运行）
     */
    public static void main(String[] args) throws Exception {
        Path demoDir = Files.createTempDirectory("tpcm-file-utils-demo-");
        try {
            Path textFile = joinPath(demoDir, "docs", "demo.txt");
            writeString(textFile, "Line-1\nLine-2\nLine-3");

            System.out.println("=== 1. 按行号插入与头部前置拼接 ===");
            insertLineAt(textFile, 2, "Inserted-Before-Line-2");
            insertAfterAnchor(textFile, "Line-3", "Appended-After-Anchor", true, StandardCharsets.UTF_8);
            prependString(textFile, "# Header\n");
            System.out.println(readString(textFile));

            System.out.println("\n=== 2. 按字节偏移量无损插入与原位覆写 ===");
            Path binFile = joinPath(demoDir, "offset.txt");
            writeString(binFile, "HelloWorld");
            insertStringAtOffset(binFile, 5L, " TPCM ", StandardCharsets.UTF_8);
            System.out.println("偏移量无损插入后: " + readString(binFile));
            overwriteBytesAt(binFile, 0L, "HELLO".getBytes(StandardCharsets.UTF_8));
            System.out.println("偏移量原位覆写后: " + readString(binFile));

            System.out.println("\n=== 3. 多文件合并与文件名扩展名前拼接 ===");
            Path part1 = joinPath(demoDir, "part1.txt");
            Path part2 = joinPath(demoDir, "part2.txt");
            Path merged = joinPath(demoDir, insertFilenameSuffix("merged.txt", "_2026"));
            writeString(part1, "Part-A");
            writeString(part2, "Part-B");
            mergeFiles(List.of(part1, part2), merged, "\n".getBytes(StandardCharsets.UTF_8));
            System.out.println("合并目标文件名: " + merged.getFileName());
            System.out.println("合并内容:\n" + readString(merged));
        } finally {
            deleteRecursively(demoDir);
        }
    }
}
