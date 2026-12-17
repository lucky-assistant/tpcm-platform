package com.acjs.tpcm.common.utils;

import com.acjs.tpcm.common.exception.BizException;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 纯 JDK NIO 文件安全防护工具类（零 Servlet / 零 Spring 耦合）
 * <p>
 * 职责聚焦【安全边界与防攻击校验】（通用 IO、扩展名与体积格式化已统一归口至 {@link FileUtils}）：
 * 1. 严格的 {@link Path#normalize()} 路径边界守卫，100% 阻断 {@code ../../etc/passwd} 目录穿越及根目录越权操作；
 * 2. 基于文件头魔数（Magic Number）校验真实二进制格式，防止攻击者将脚本木马改后缀 {@code .png} 混入；
 * 3. 下载展示文件名净化，消除换行符与特殊字符以防范 HTTP 响应头拆分攻击。
 * </p>
 */
public final class FileSafeUtils {

    /**
     * 默认允许上传的安全文件扩展名白名单
     */
    public static final Set<String> DEFAULT_ALLOWED_EXTENSIONS = Set.of(
            "jpg", "jpeg", "png", "gif", "webp",
            "pdf", "txt", "csv",
            "doc", "docx", "xls", "xlsx", "ppt", "pptx",
            "zip"
    );

    /**
     * 常见二进制文件扩展名与期望的十六进制文件头魔数前缀映射表
     */
    private static final Map<String, Set<String>> MAGIC_HEADER_MAP = Map.ofEntries(
            Map.entry("jpg", Set.of("ffd8ff")),
            Map.entry("jpeg", Set.of("ffd8ff")),
            Map.entry("png", Set.of("89504e47")),
            Map.entry("gif", Set.of("47494638")),
            Map.entry("webp", Set.of("52494646")),
            Map.entry("pdf", Set.of("25504446")),
            // ZIP 与 OOXML (docx/xlsx/pptx) 底层均为 PK 压缩头 504b0304
            Map.entry("zip", Set.of("504b0304")),
            Map.entry("docx", Set.of("504b0304")),
            Map.entry("xlsx", Set.of("504b0304")),
            Map.entry("pptx", Set.of("504b0304")),
            // 传统 OLE2 Office (doc/xls/ppt) 头 d0cf11e0
            Map.entry("doc", Set.of("d0cf11e0")),
            Map.entry("xls", Set.of("d0cf11e0")),
            Map.entry("ppt", Set.of("d0cf11e0"))
    );

    private FileSafeUtils() {
    }

    /**
     * 安全拼接并校验相对子路径，严防目录穿越攻击（Path Traversal）
     *
     * @param baseDirectory 允许访问的根目录
     * @param relativePath  外部传入的相对路径
     * @return 归一化且确认处于 baseDirectory 内部的绝对安全路径
     */
    public static Path resolveSafePath(Path baseDirectory, String relativePath) {
        if (baseDirectory == null || relativePath == null || relativePath.isBlank()) {
            throw new BizException("文件路径不能为空");
        }
        if (relativePath.indexOf('\0') >= 0) {
            throw new BizException("检测到非法空字节文件路径");
        }
        Path normalizedBase = baseDirectory.toAbsolutePath().normalize();
        // 去除前导斜杠防止 resolve 直接覆盖根路径
        String cleanRelative = relativePath.replace('\\', '/').replaceFirst("^/+", "");
        if (cleanRelative.isBlank()) {
            throw new BizException("非法的文件访问路径（不允许直接指向根目录）");
        }
        Path resolved = normalizedBase.resolve(cleanRelative).normalize();
        if (!resolved.startsWith(normalizedBase) || resolved.equals(normalizedBase)) {
            throw new BizException("非法的文件访问路径（触发目录穿越拦截）");
        }
        return resolved;
    }

    /**
     * 提取文件小写扩展名（主归口已迁移至 {@link FileUtils#getExtensionLower(String)}，此处保留兼容委托）
     */
    public static String getExtensionLower(String filename) {
        return FileUtils.getExtensionLower(filename);
    }

    /**
     * 净化下载展示用的原始文件名（移除换行符与路径控制符，防 HTTP 响应头拆分攻击）
     */
    public static String sanitizeDisplayFilename(String originalName) {
        if (originalName == null || originalName.isBlank()) {
            return "unnamed_file";
        }
        String justName = originalName.replace('\\', '/');
        int slashIdx = justName.lastIndexOf('/');
        if (slashIdx >= 0) {
            justName = justName.substring(slashIdx + 1);
        }
        String sanitized = justName.replaceAll("[\\r\\n\"<>|:*?]", "_").trim();
        return sanitized.isEmpty() ? "unnamed_file" : sanitized;
    }

    /**
     * 校验上传文件的扩展名白名单与文件头魔数真实性
     *
     * @param filename         原始文件名
     * @param firstHeaderBytes 文件流前部字节内容（二进制魔数至少需 8 字节，文本脚本特征检测建议读取 64~512 字节）
     * @param allowedExts      允许的扩展名集合（传 null 使用默认安全白名单）
     */
    public static void verifyExtensionAndMagic(String filename, byte[] firstHeaderBytes, Set<String> allowedExts) {
        String ext = getExtensionLower(filename);
        Set<String> whitelist = (allowedExts == null || allowedExts.isEmpty()) ? DEFAULT_ALLOWED_EXTENSIONS : allowedExts;
        if (ext.isEmpty() || !whitelist.contains(ext)) {
            throw new BizException("不支持的文件类型 [." + ext + "]，禁止上传");
        }

        // 对纯文本类（txt/csv）拦截脚本标签特征；对二进制格式校验文件魔数头
        if ("txt".equals(ext) || "csv".equals(ext)) {
            if (firstHeaderBytes != null && firstHeaderBytes.length > 0) {
                String headStr = new String(firstHeaderBytes, java.nio.charset.StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
                if (headStr.contains("<script") || headStr.contains("<!doctype html") || headStr.contains("<%")) {
                    throw new BizException("文本文件内容包含可执行脚本特征，禁止上传");
                }
            }
            return;
        }

        Set<String> expectedMagics = MAGIC_HEADER_MAP.get(ext);
        if (expectedMagics != null) {
            if (firstHeaderBytes == null || firstHeaderBytes.length < 4) {
                throw new BizException("文件内容为空或文件头损坏");
            }
            String actualHex = toHexPrefix(firstHeaderBytes, 8);
            boolean matched = expectedMagics.stream().anyMatch(actualHex::startsWith);
            if (!matched) {
                throw new BizException("文件真实二进制格式与后缀 [." + ext + "] 不匹配，疑似伪装文件");
            }
        }
    }

    /**
     * 从支持 mark 的流或头部读取前 N 字节（辅助方法）
     */
    public static byte[] readHeaderBytes(InputStream in, int length) throws IOException {
        byte[] buf = new byte[length];
        int total = 0;
        while (total < length) {
            int r = in.read(buf, total, length - total);
            if (r == -1) {
                break;
            }
            total += r;
        }
        if (total == length) {
            return buf;
        }
        byte[] exact = new byte[total];
        System.arraycopy(buf, 0, exact, 0, total);
        return exact;
    }

    /**
     * 线程安全的文件字节大小可读格式化（主归口已迁移至 {@link FileUtils#formatReadableSize(long)}，此处保留兼容委托）
     */
    public static String formatReadableSize(long sizeBytes) {
        return FileUtils.formatReadableSize(sizeBytes);
    }

    private static String toHexPrefix(byte[] bytes, int maxLen) {
        int limit = Math.min(bytes.length, maxLen);
        StringBuilder sb = new StringBuilder(limit * 2);
        for (int i = 0; i < limit; i++) {
            sb.append(String.format("%02x", bytes[i] & 0xFF));
        }
        return sb.toString();
    }

    /**
     * 完整用法演示示例（可直接运行）
     */
    public static void main(String[] args) {
        Path base = Path.of("/tmp/tpcm-uploads");
        System.out.println("安全相对路径 : " + resolveSafePath(base, "2026/12/demo.png"));
        System.out.println("提取扩展名   : " + getExtensionLower("report.FINAL.PDF"));
        System.out.println("净化文件名   : " + sanitizeDisplayFilename("../../恶意\r\n文件名*.txt"));
        System.out.println("体积格式化   : " + formatReadableSize(15_728_640L));
        verifyExtensionAndMagic("avatar.png", new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A}, null);
        System.out.println("PNG 文件头魔数校验通过");
    }
}
