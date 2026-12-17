package com.acjs.tpcm.framework.file;

import com.acjs.tpcm.common.utils.FileSafeUtils;
import jakarta.servlet.http.HttpServletResponse;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;

/**
 * Web 二进制文件流安全响应下载工具类
 * <p>
 * 解决文件下载三大工程痛点：
 * 1. 严格遵循 RFC 5987 标准设置 {@code Content-Disposition: attachment; filename*=UTF-8''...}，兼容全浏览器及国产信创浏览器中文零乱码；
 * 2. 16KB 缓冲区流式写出，绝不将大文件一次性读入堆内存引发 OOM；
 * 3. 强制设置 {@code X-Content-Type-Options: nosniff}，防止浏览器将下载附件解析为网页触发存储型 XSS。
 * </p>
 */
public final class WebFileDownloadUtils {

    private static final int BUFFER_SIZE = 16 * 1024;

    private WebFileDownloadUtils() {
    }

    /**
     * 设置标准 RFC 5987 防中文乱码与防嗅探安全响应头
     */
    public static void applyAttachmentHeaders(HttpServletResponse response, String displayFilename, String contentType) {
        String safeName = FileSafeUtils.sanitizeDisplayFilename(displayFilename);
        String encodedName = URLEncoder.encode(safeName, StandardCharsets.UTF_8).replace("+", "%20");

        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(contentType == null ? "application/octet-stream" : contentType);
        response.setHeader("X-Content-Type-Options", "nosniff");
        String existingExpose = response.getHeader("Access-Control-Expose-Headers");
        if (existingExpose == null || existingExpose.isBlank()) {
            response.setHeader("Access-Control-Expose-Headers", "Content-Disposition, X-Trace-Id");
        } else if (!existingExpose.contains("Content-Disposition")) {
            response.setHeader("Access-Control-Expose-Headers", existingExpose + ", Content-Disposition");
        }
        response.setHeader("Content-Disposition",
                "attachment; filename=\"" + encodedName + "\"; filename*=UTF-8''" + encodedName);
    }

    /**
     * 将输入流以 16KB 缓冲块流式传输给客户端浏览器（仅关闭调用方传入的输入流，响应输出流交由 Servlet 容器管理）
     */
    public static void writeStream(HttpServletResponse response, InputStream inputStream, String displayFilename)
            throws IOException {
        Objects.requireNonNull(response, "response 不能为 null");
        Objects.requireNonNull(inputStream, "inputStream 不能为 null");
        applyAttachmentHeaders(response, displayFilename, "application/octet-stream");
        try (InputStream in = inputStream) {
            OutputStream out = response.getOutputStream();
            byte[] buffer = new byte[BUFFER_SIZE];
            int bytesRead;
            while ((bytesRead = in.read(buffer)) != -1) {
                out.write(buffer, 0, bytesRead);
            }
            out.flush();
        }
    }
}
