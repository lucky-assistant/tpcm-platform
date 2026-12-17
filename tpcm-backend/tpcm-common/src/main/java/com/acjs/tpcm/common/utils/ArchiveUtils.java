package com.acjs.tpcm.common.utils;

import com.acjs.tpcm.common.exception.BizException;
import org.apache.commons.compress.archivers.ArchiveEntry;
import org.apache.commons.compress.archivers.ArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream;
import org.apache.commons.compress.compressors.gzip.GzipCompressorOutputStream;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 通用多格式安全归档与解压缩工具类（基于 Apache Commons Compress，零 Spring / Servlet 耦合）
 * <p>
 * 支持格式：{@code .zip}、{@code .tar}、{@code .tar.gz} / {@code .tgz}、{@code .gz}。
 * <br/>
 * 内置两道核心生产安全防线：
 * 1. 【防 Zip Slip / Tar Slip 目录穿越】：每个归档条目路径均经 {@link FileSafeUtils#resolveSafePath} 边界校验，拒绝 {@code ../../} 越界写入；
 * 2. 【防 Zip Bomb 压缩炸弹】：强制限制单次解压最大条目数（默认 10,000）与解压总字节上限（默认 512MB），防止恶意畸形压缩包撑爆磁盘或内存。
 * </p>
 */
public final class ArchiveUtils {

    private static final int BUFFER_SIZE = 8192;

    /**
     * 默认单次解压安全上限：最多 10,000 个条目，总大小不超过 512 MB
     */
    public static final int DEFAULT_MAX_ENTRIES = 10_000;
    public static final long DEFAULT_MAX_TOTAL_BYTES = 512L * 1024 * 1024;

    private ArchiveUtils() {
    }

    // ========================================================================
    // 一、 统一自动识别解压入口
    // ========================================================================

    /**
     * 自动根据文件后缀识别格式（.zip / .tar / .tar.gz / .tgz / .gz）并安全解压至目标目录
     */
    public static void extract(Path archiveFile, Path destDir) {
        extract(archiveFile, destDir, DEFAULT_MAX_ENTRIES, DEFAULT_MAX_TOTAL_BYTES);
    }

    /**
     * 自动识别格式并按自定义安全阈值解压
     */
    public static void extract(Path archiveFile, Path destDir, int maxEntries, long maxTotalBytes) {
        if (archiveFile == null || !Files.isRegularFile(archiveFile)) {
            throw new IllegalArgumentException("待解压的归档文件不存在");
        }
        String rawName = archiveFile.getFileName().toString();
        String lowerName = rawName.toLowerCase(Locale.ROOT);
        if (lowerName.endsWith(".zip")) {
            unzip(archiveFile, destDir, maxEntries, maxTotalBytes);
        } else if (lowerName.endsWith(".tar.gz") || lowerName.endsWith(".tgz")) {
            untarGz(archiveFile, destDir, maxEntries, maxTotalBytes);
        } else if (lowerName.endsWith(".tar")) {
            untar(archiveFile, destDir, maxEntries, maxTotalBytes);
        } else if (lowerName.endsWith(".gz")) {
            String outName = rawName.substring(0, rawName.length() - 3);
            if (outName.isBlank()) {
                outName = "extracted_file";
            }
            Path outFile = FileSafeUtils.resolveSafePath(destDir, outName);
            ungzip(archiveFile, outFile, maxTotalBytes);
        } else {
            throw new BizException("不支持的归档压缩格式: " + rawName);
        }
    }

    // ========================================================================
    // 二、 分格式安全解压（ZIP / TAR / TAR.GZ / GZ）
    // ========================================================================

    public static void unzip(Path zipFile, Path destDir) {
        unzip(zipFile, destDir, DEFAULT_MAX_ENTRIES, DEFAULT_MAX_TOTAL_BYTES);
    }

    public static void unzip(Path zipFile, Path destDir, int maxEntries, long maxTotalBytes) {
        FileUtils.ensureDirectory(destDir);
        try (InputStream fis = new BufferedInputStream(Files.newInputStream(zipFile));
             ZipArchiveInputStream zis = new ZipArchiveInputStream(fis, StandardCharsets.UTF_8.name(), true, true)) {
            extractArchiveStream(zis, destDir, maxEntries, maxTotalBytes);
        } catch (IOException e) {
            throw new UncheckedIOException("ZIP 解压失败: " + zipFile, e);
        }
    }

    public static void untar(Path tarFile, Path destDir) {
        untar(tarFile, destDir, DEFAULT_MAX_ENTRIES, DEFAULT_MAX_TOTAL_BYTES);
    }

    public static void untar(Path tarFile, Path destDir, int maxEntries, long maxTotalBytes) {
        FileUtils.ensureDirectory(destDir);
        try (InputStream fis = new BufferedInputStream(Files.newInputStream(tarFile));
             TarArchiveInputStream tis = new TarArchiveInputStream(fis, StandardCharsets.UTF_8.name())) {
            extractArchiveStream(tis, destDir, maxEntries, maxTotalBytes);
        } catch (IOException e) {
            throw new UncheckedIOException("TAR 解压失败: " + tarFile, e);
        }
    }

    public static void untarGz(Path tarGzFile, Path destDir) {
        untarGz(tarGzFile, destDir, DEFAULT_MAX_ENTRIES, DEFAULT_MAX_TOTAL_BYTES);
    }

    public static void untarGz(Path tarGzFile, Path destDir, int maxEntries, long maxTotalBytes) {
        FileUtils.ensureDirectory(destDir);
        try (InputStream fis = new BufferedInputStream(Files.newInputStream(tarGzFile));
             GzipCompressorInputStream gzis = new GzipCompressorInputStream(fis);
             TarArchiveInputStream tis = new TarArchiveInputStream(gzis, StandardCharsets.UTF_8.name())) {
            extractArchiveStream(tis, destDir, maxEntries, maxTotalBytes);
        } catch (IOException e) {
            throw new UncheckedIOException("TAR.GZ 解压失败: " + tarGzFile, e);
        }
    }

    public static void ungzip(Path gzFile, Path targetFile, long maxTotalBytes) {
        if (gzFile == null || !Files.isRegularFile(gzFile)) {
            throw new IllegalArgumentException("待解压的 GZIP 文件不存在");
        }
        validateTargetNotInsideSource(gzFile, targetFile);
        FileUtils.ensureParentDir(targetFile);
        boolean success = false;
        try (InputStream fis = new BufferedInputStream(Files.newInputStream(gzFile));
             GzipCompressorInputStream gzis = new GzipCompressorInputStream(fis);
             OutputStream fos = new BufferedOutputStream(Files.newOutputStream(targetFile))) {
            copyWithLimit(gzis, fos, 0L, maxTotalBytes);
            success = true;
        } catch (IOException e) {
            throw new UncheckedIOException("GZIP 解压失败: " + gzFile, e);
        } finally {
            if (!success) {
                try {
                    Files.deleteIfExists(targetFile);
                } catch (IOException ignored) {
                }
            }
        }
    }

    // ========================================================================
    // 三、 分格式打包压缩（ZIP / TAR / TAR.GZ / GZ）
    // ========================================================================

    /**
     * 将文件或整个目录打包为 ZIP 文件（保留空子目录，自动防止目标压缩包位于源目录内部导致自包含死循环）
     */
    public static Path zip(Path sourcePath, Path targetZipFile) {
        validateSourceExists(sourcePath);
        validateTargetNotInsideSource(sourcePath, targetZipFile);
        FileUtils.ensureParentDir(targetZipFile);
        Path normalizedSource = sourcePath.toAbsolutePath().normalize();
        Path normalizedTarget = targetZipFile.toAbsolutePath().normalize();
        try (OutputStream fos = new BufferedOutputStream(Files.newOutputStream(normalizedTarget));
             ZipArchiveOutputStream zos = new ZipArchiveOutputStream(fos)) {
            zos.setEncoding(StandardCharsets.UTF_8.name());
            Path baseDir = Files.isDirectory(normalizedSource) ? normalizedSource : normalizedSource.getParent();
            Files.walkFileTree(normalizedSource, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                    if (!dir.equals(normalizedSource)) {
                        String dirEntryName = toUnixRelativePath(baseDir, dir) + "/";
                        ZipArchiveEntry dirEntry = new ZipArchiveEntry(dir.toFile(), dirEntryName);
                        zos.putArchiveEntry(dirEntry);
                        zos.closeArchiveEntry();
                    }
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    if (file.toAbsolutePath().normalize().equals(normalizedTarget)) {
                        return FileVisitResult.CONTINUE;
                    }
                    String entryName = toUnixRelativePath(baseDir, file);
                    ZipArchiveEntry entry = new ZipArchiveEntry(file.toFile(), entryName);
                    zos.putArchiveEntry(entry);
                    Files.copy(file, zos);
                    zos.closeArchiveEntry();
                    return FileVisitResult.CONTINUE;
                }
            });
            zos.finish();
            return targetZipFile;
        } catch (IOException e) {
            throw new UncheckedIOException("ZIP 打包失败: " + sourcePath, e);
        }
    }

    /**
     * 将文件或整个目录打包为 TAR 文件
     */
    public static Path tar(Path sourcePath, Path targetTarFile) {
        validateSourceExists(sourcePath);
        validateTargetNotInsideSource(sourcePath, targetTarFile);
        FileUtils.ensureParentDir(targetTarFile);
        try (OutputStream fos = new BufferedOutputStream(Files.newOutputStream(targetTarFile));
             TarArchiveOutputStream tos = createTarOutputStream(fos)) {
            writeTarEntries(sourcePath, targetTarFile, tos);
            tos.finish();
            return targetTarFile;
        } catch (IOException e) {
            throw new UncheckedIOException("TAR 打包失败: " + sourcePath, e);
        }
    }

    /**
     * 将文件或整个目录打包压缩为 TAR.GZ 文件
     */
    public static Path tarGz(Path sourcePath, Path targetTarGzFile) {
        validateSourceExists(sourcePath);
        validateTargetNotInsideSource(sourcePath, targetTarGzFile);
        FileUtils.ensureParentDir(targetTarGzFile);
        try (OutputStream fos = new BufferedOutputStream(Files.newOutputStream(targetTarGzFile));
             GzipCompressorOutputStream gzos = new GzipCompressorOutputStream(fos);
             TarArchiveOutputStream tos = createTarOutputStream(gzos)) {
            writeTarEntries(sourcePath, targetTarGzFile, tos);
            tos.finish();
            return targetTarGzFile;
        } catch (IOException e) {
            throw new UncheckedIOException("TAR.GZ 打包失败: " + sourcePath, e);
        }
    }

    /**
     * 将单个文件压缩为 GZIP (.gz)
     */
    public static Path gzip(Path sourceFile, Path targetGzFile) {
        if (sourceFile == null || !Files.isRegularFile(sourceFile)) {
            throw new IllegalArgumentException("GZIP 压缩源必须为存在的普通文件");
        }
        validateTargetNotInsideSource(sourceFile, targetGzFile);
        FileUtils.ensureParentDir(targetGzFile);
        try (InputStream fis = new BufferedInputStream(Files.newInputStream(sourceFile));
             OutputStream fos = new BufferedOutputStream(Files.newOutputStream(targetGzFile));
             GzipCompressorOutputStream gzos = new GzipCompressorOutputStream(fos)) {
            fis.transferTo(gzos);
            return targetGzFile;
        } catch (IOException e) {
            throw new UncheckedIOException("GZIP 压缩失败: " + sourceFile, e);
        }
    }

    /**
     * 将多个分散文件按文件名打包为一个 ZIP 文件
     *
     * @param sourceFiles   待打包的普通文件列表
     * @param targetZipFile 目标 ZIP 文件路径
     * @return 生成的 ZIP 文件路径
     */
    public static Path zipFiles(List<Path> sourceFiles, Path targetZipFile) {
        if (CollectionUtils.isEmpty(sourceFiles)) {
            throw new IllegalArgumentException("待打包的源文件列表不能为空");
        }
        if (targetZipFile == null) {
            throw new IllegalArgumentException("目标归档文件路径不能为空");
        }
        Path normTarget = targetZipFile.toAbsolutePath().normalize();
        Set<String> seenNames = new HashSet<>();
        for (Path file : sourceFiles) {
            if (file == null || !Files.isRegularFile(file)) {
                throw new IllegalArgumentException("待打包的文件不存在或非普通文件: " + file);
            }
            if (file.toAbsolutePath().normalize().equals(normTarget)) {
                throw new IllegalArgumentException("目标归档文件不能与待打包源文件相同: " + file);
            }
            String entryName = file.getFileName().toString();
            if (!seenNames.add(entryName)) {
                throw new IllegalArgumentException("待打包文件列表存在重名条目，请先重命名后再打包: " + entryName);
            }
        }
        FileUtils.ensureParentDir(targetZipFile);
        try (OutputStream fos = new BufferedOutputStream(Files.newOutputStream(targetZipFile));
             ZipArchiveOutputStream zos = new ZipArchiveOutputStream(fos)) {
            zos.setEncoding(StandardCharsets.UTF_8.name());
            for (Path file : sourceFiles) {
                ZipArchiveEntry entry = new ZipArchiveEntry(file.toFile(), file.getFileName().toString());
                zos.putArchiveEntry(entry);
                Files.copy(file, zos);
                zos.closeArchiveEntry();
            }
            zos.finish();
            return targetZipFile;
        } catch (IOException e) {
            throw new UncheckedIOException("多文件 ZIP 打包失败: " + targetZipFile, e);
        }
    }

    /**
     * 内存字节数组 GZIP 压缩（常用于大文本缓存存储或跨服务消息体压缩）
     */
    public static byte[] gzipBytes(byte[] rawBytes) {
        if (rawBytes == null || rawBytes.length == 0) {
            return new byte[0];
        }
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             GzipCompressorOutputStream gzos = new GzipCompressorOutputStream(baos)) {
            gzos.write(rawBytes);
            gzos.finish();
            return baos.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("内存 GZIP 压缩失败", e);
        }
    }

    /**
     * 内存字节数组 GZIP 解压（内置最大解压字节上限，防恶意压缩炸弹撑爆堆内存）
     *
     * @param compressedBytes GZIP 压缩字节
     * @param maxOutputBytes  允许解压出的最大字节数（例如 10MB）
     * @return 解压后的原始字节数组
     */
    public static byte[] ungzipBytes(byte[] compressedBytes, long maxOutputBytes) {
        if (compressedBytes == null || compressedBytes.length == 0) {
            return new byte[0];
        }
        long limit = maxOutputBytes > 0 ? maxOutputBytes : DEFAULT_MAX_TOTAL_BYTES;
        try (ByteArrayInputStream bais = new ByteArrayInputStream(compressedBytes);
             GzipCompressorInputStream gzis = new GzipCompressorInputStream(bais);
             ByteArrayOutputStream baos = new ByteArrayOutputStream()) {
            copyWithLimit(gzis, baos, 0L, limit);
            return baos.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException("内存 GZIP 解压失败", e);
        }
    }

    // ========================================================================
    // 四、 内部安全解压与公共辅助方法
    // ========================================================================

    private static void extractArchiveStream(
            ArchiveInputStream<?> ais,
            Path destDir,
            int maxEntries,
            long maxTotalBytes) throws IOException {
        int entryCount = 0;
        long totalBytes = 0L;
        ArchiveEntry entry;
        while ((entry = ais.getNextEntry()) != null) {
            if (!ais.canReadEntryData(entry)) {
                continue;
            }
            if (++entryCount > maxEntries) {
                throw new BizException("归档文件条目数超出安全上限 (" + maxEntries + ")，已中止解压");
            }
            String entryName = entry.getName();
            if (entryName == null || entryName.isBlank()) {
                continue;
            }
            // 跳过指向根目录本身的归档条目（如 tar 常见的 "./"），避免被安全路径守卫误判
            String trimmedEntry = entryName.replace('\\', '/').replaceFirst("^/+", "");
            if (entry.isDirectory() && (trimmedEntry.isEmpty() || ".".equals(trimmedEntry) || "./".equals(trimmedEntry))) {
                continue;
            }
            // 跳过符号链接条目（覆盖 TAR 与 ZIP Unix 软链），防止软链逃逸目录穿越
            if (entry instanceof TarArchiveEntry tarEntry && (tarEntry.isSymbolicLink() || tarEntry.isLink())) {
                continue;
            }
            if (entry instanceof ZipArchiveEntry zipEntry && zipEntry.isUnixSymlink()) {
                continue;
            }
            Path resolved = FileSafeUtils.resolveSafePath(destDir, entryName);
            if (entry.isDirectory()) {
                Files.createDirectories(resolved);
            } else {
                FileUtils.ensureParentDir(resolved);
                try (OutputStream out = new BufferedOutputStream(Files.newOutputStream(resolved))) {
                    totalBytes = copyWithLimit(ais, out, totalBytes, maxTotalBytes);
                }
            }
        }
    }

    private static long copyWithLimit(InputStream in, OutputStream out, long currentTotal, long maxTotalBytes)
            throws IOException {
        byte[] buffer = new byte[BUFFER_SIZE];
        long total = currentTotal;
        int len;
        while ((len = in.read(buffer)) != -1) {
            total += len;
            if (total > maxTotalBytes) {
                throw new BizException("解压后总数据量超出安全上限 (" + FileUtils.formatReadableSize(maxTotalBytes) + ")，疑似压缩炸弹已拦截");
            }
            out.write(buffer, 0, len);
        }
        return total;
    }

    private static TarArchiveOutputStream createTarOutputStream(OutputStream out) {
        TarArchiveOutputStream tos = new TarArchiveOutputStream(out, StandardCharsets.UTF_8.name());
        tos.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
        tos.setBigNumberMode(TarArchiveOutputStream.BIGNUMBER_POSIX);
        return tos;
    }

    private static void writeTarEntries(Path sourcePath, Path targetArchiveFile, TarArchiveOutputStream tos)
            throws IOException {
        Path normalizedSource = sourcePath.toAbsolutePath().normalize();
        Path normalizedTarget = targetArchiveFile.toAbsolutePath().normalize();
        Path baseDir = Files.isDirectory(normalizedSource) ? normalizedSource : normalizedSource.getParent();
        Files.walkFileTree(normalizedSource, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) throws IOException {
                if (!dir.equals(normalizedSource)) {
                    String dirEntryName = toUnixRelativePath(baseDir, dir) + "/";
                    TarArchiveEntry dirEntry = new TarArchiveEntry(dir.toFile(), dirEntryName);
                    tos.putArchiveEntry(dirEntry);
                    tos.closeArchiveEntry();
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                if (file.toAbsolutePath().normalize().equals(normalizedTarget)) {
                    return FileVisitResult.CONTINUE;
                }
                String entryName = toUnixRelativePath(baseDir, file);
                TarArchiveEntry entry = new TarArchiveEntry(file.toFile(), entryName);
                tos.putArchiveEntry(entry);
                Files.copy(file, tos);
                tos.closeArchiveEntry();
                return FileVisitResult.CONTINUE;
            }
        });
    }

    private static void validateSourceExists(Path sourcePath) {
        if (sourcePath == null || !Files.exists(sourcePath)) {
            throw new IllegalArgumentException("待打包的源文件或目录不存在");
        }
    }

    private static void validateTargetNotInsideSource(Path sourcePath, Path targetArchiveFile) {
        if (targetArchiveFile == null) {
            throw new IllegalArgumentException("目标归档文件路径不能为空");
        }
        Path normSource = sourcePath.toAbsolutePath().normalize();
        Path normTarget = targetArchiveFile.toAbsolutePath().normalize();
        if (normTarget.equals(normSource)) {
            throw new IllegalArgumentException("目标归档文件不能与源文件相同，防止覆盖破坏源文件");
        }
        if (Files.isDirectory(normSource) && normTarget.startsWith(normSource)) {
            throw new IllegalArgumentException("目标归档文件不能存放在待打包源目录内部，防止自包含死循环");
        }
    }

    private static String toUnixRelativePath(Path baseDir, Path file) {
        Path rel = (baseDir == null) ? file.getFileName() : baseDir.relativize(file);
        return rel.toString().replace('\\', '/');
    }

    /**
     * 完整用法演示示例（涵盖目录 ZIP/TAR.GZ 打包与自动识别解压、内存字节 GZIP 压缩还原）
     */
    public static void main(String[] args) throws Exception {
        Path tempRoot = Files.createTempDirectory("tpcm-archive-demo-");
        try {
            Path srcDir = FileUtils.joinPath(tempRoot, "src");
            FileUtils.writeString(FileUtils.joinPath(srcDir, "hello.txt"), "TPCM Archive Demo");
            Path zipFile = FileUtils.joinPath(tempRoot, "demo.zip");
            Path unzipDir = FileUtils.joinPath(tempRoot, "out");

            zip(srcDir, zipFile);
            extract(zipFile, unzipDir);
            System.out.println("ZIP 解压还原内容: " + FileUtils.readString(FileUtils.joinPath(unzipDir, "hello.txt")));

            byte[] payload = "重复文本压缩演示-TPCM-".repeat(20).getBytes(StandardCharsets.UTF_8);
            byte[] gz = gzipBytes(payload);
            byte[] restored = ungzipBytes(gz, 1024 * 1024);
            System.out.printf("内存 GZIP 压缩: 原始=%dB -> 压缩后=%dB | 还原一致=%b%n",
                    payload.length, gz.length, java.util.Arrays.equals(payload, restored));
        } finally {
            FileUtils.deleteRecursively(tempRoot);
        }
    }
}
