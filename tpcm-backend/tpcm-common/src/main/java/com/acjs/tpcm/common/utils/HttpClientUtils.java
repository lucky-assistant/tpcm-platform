package com.acjs.tpcm.common.utils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.StringJoiner;

/**
 * 轻量级通用 HTTP 客户端工具类（基于 JDK 原生 {@link HttpClient}，零三方依赖）
 * <p>
 * 覆盖高频外部接口调用场景：
 * 1. GET（支持 Query 参数安全 URL 编码拼接）、POST JSON、POST Form 表单、PUT JSON、DELETE；
 * 2. 支持自定义请求头与单次请求超时时间（内置默认 10s 连接超时 / 15s 读取超时）；
 * 3. 支持二进制文件直下至本地磁盘 {@link #downloadToFile}（流式落盘防大文件 OOM）；
 * 4. 底层复用线程安全的共享 {@link HttpClient} 单例（支持 HTTP/2 与连接池复用）。
 * </p>
 */
public final class HttpClientUtils {

    private static final Duration DEFAULT_CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration DEFAULT_REQUEST_TIMEOUT = Duration.ofSeconds(15);
    /** 默认文本响应体最大字节数上限（10 MB），防止恶意或异常超大响应引发 OOM */
    public static final long DEFAULT_MAX_RESPONSE_BYTES = 10L * 1024 * 1024;
    /** 默认流式下载单文件最大字节数上限（200 MB），防止磁盘被打满 */
    public static final long DEFAULT_MAX_DOWNLOAD_BYTES = 200L * 1024 * 1024;

    private static final HttpClient SHARED_CLIENT = HttpClient.newBuilder()
            .connectTimeout(DEFAULT_CONNECT_TIMEOUT)
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /**
     * HTTP 响应封装载体
     *
     * @param statusCode HTTP 状态码（如 200 / 404 / 500）
     * @param headers    响应头映射
     * @param body       UTF-8 响应体文本
     */
    public record HttpResult(int statusCode, Map<String, List<String>> headers, String body) {

        /**
         * 判断 HTTP 状态码是否为 2xx 成功范围
         */
        public boolean is2xx() {
            return statusCode >= 200 && statusCode < 300;
        }

        /**
         * 提取单个响应头首个值（大小写不敏感）
         */
        public String firstHeader(String name) {
            if (headers == null || name == null) {
                return null;
            }
            for (Map.Entry<String, List<String>> entry : headers.entrySet()) {
                if (name.equalsIgnoreCase(entry.getKey()) && entry.getValue() != null && !entry.getValue().isEmpty()) {
                    return entry.getValue().get(0);
                }
            }
            return null;
        }
    }

    private HttpClientUtils() {
    }

    // ========================================================================
    // 一、 GET / POST / PUT / DELETE 快捷方法
    // ========================================================================

    public static HttpResult get(String url) {
        return get(url, null, null, DEFAULT_REQUEST_TIMEOUT);
    }

    public static HttpResult get(String url, Map<String, ?> queryParams, Map<String, String> headers) {
        return get(url, queryParams, headers, DEFAULT_REQUEST_TIMEOUT);
    }

    public static HttpResult get(
            String url, Map<String, ?> queryParams, Map<String, String> headers, Duration timeout) {
        String fullUrl = appendQueryParams(url, queryParams);
        HttpRequest.Builder builder = newRequestBuilder(fullUrl, headers, timeout).GET();
        return sendString(builder.build());
    }

    public static HttpResult postJson(String url, String jsonBody) {
        return postJson(url, jsonBody, null, DEFAULT_REQUEST_TIMEOUT);
    }

    public static HttpResult postJson(
            String url, String jsonBody, Map<String, String> headers, Duration timeout) {
        HttpRequest.Builder builder = newRequestBuilder(url, headers, timeout);
        if (!hasHeaderIgnoreCase(headers, "Content-Type")) {
            builder.header("Content-Type", "application/json; charset=UTF-8");
        }
        builder.POST(HttpRequest.BodyPublishers.ofString(jsonBody == null ? "" : jsonBody, StandardCharsets.UTF_8));
        return sendString(builder.build());
    }

    public static HttpResult postForm(
            String url, Map<String, ?> formData, Map<String, String> headers, Duration timeout) {
        String formBody = buildEncodedQuery(formData);
        HttpRequest.Builder builder = newRequestBuilder(url, headers, timeout);
        if (!hasHeaderIgnoreCase(headers, "Content-Type")) {
            builder.header("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8");
        }
        builder.POST(HttpRequest.BodyPublishers.ofString(formBody, StandardCharsets.UTF_8));
        return sendString(builder.build());
    }

    public static HttpResult putJson(
            String url, String jsonBody, Map<String, String> headers, Duration timeout) {
        HttpRequest.Builder builder = newRequestBuilder(url, headers, timeout);
        if (!hasHeaderIgnoreCase(headers, "Content-Type")) {
            builder.header("Content-Type", "application/json; charset=UTF-8");
        }
        builder.PUT(HttpRequest.BodyPublishers.ofString(jsonBody == null ? "" : jsonBody, StandardCharsets.UTF_8));
        return sendString(builder.build());
    }

    public static HttpResult delete(String url, Map<String, String> headers, Duration timeout) {
        HttpRequest.Builder builder = newRequestBuilder(url, headers, timeout).DELETE();
        return sendString(builder.build());
    }

    /**
     * 流式下载远程文件并安全落盘（先写同目录临时文件，仅 2xx 成功时原子替换目标文件，防 404/500 错误页污染与大文件 OOM）
     *
     * @param url        下载地址
     * @param headers    可选请求头（如鉴权 Token）
     * @param targetFile 目标落盘文件路径
     * @param timeout    请求超时时间
     * @return HTTP 状态码（非 2xx 时不会创建或覆盖 {@code targetFile}）
     */
    public static int downloadToFile(String url, Map<String, String> headers, Path targetFile, Duration timeout) {
        return downloadToFile(url, headers, targetFile, timeout, DEFAULT_MAX_DOWNLOAD_BYTES);
    }

    /**
     * 流式下载远程文件并安全落盘（支持自定义最大字节数上限，防止磁盘耗尽）
     *
     * @param url        下载地址
     * @param headers    可选请求头
     * @param targetFile 目标落盘文件路径
     * @param timeout    请求超时时间
     * @param maxBytes   最大允许下载字节数（{@code <= 0} 时按默认值 {@value #DEFAULT_MAX_DOWNLOAD_BYTES}）
     * @return HTTP 状态码（非 2xx 时不会创建或覆盖 {@code targetFile}）
     */
    public static int downloadToFile(
            String url, Map<String, String> headers, Path targetFile, Duration timeout, long maxBytes) {
        if (targetFile == null) {
            throw new IllegalArgumentException("目标落盘文件路径不能为空");
        }
        long limit = maxBytes <= 0 ? DEFAULT_MAX_DOWNLOAD_BYTES : maxBytes;
        FileUtils.ensureParentDir(targetFile);
        Path absTarget = targetFile.toAbsolutePath().normalize();
        Path parentDir = absTarget.getParent();
        HttpRequest request = newRequestBuilder(url, headers, timeout).GET().build();
        Path tempFile = null;
        try {
            tempFile = Files.createTempFile(parentDir, ".ks_dl_", ".part");
            HttpResponse<InputStream> response = SHARED_CLIENT.send(request, HttpResponse.BodyHandlers.ofInputStream());
            int statusCode = response.statusCode();
            try (InputStream is = response.body()) {
                if (statusCode >= 200 && statusCode < 300) {
                    writeBoundedStreamToFile(is, tempFile, limit);
                    try {
                        Files.move(tempFile, absTarget, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                    } catch (AtomicMoveNotSupportedException e) {
                        Files.move(tempFile, absTarget, StandardCopyOption.REPLACE_EXISTING);
                    }
                    tempFile = null;
                } else {
                    FileUtils.deleteQuietly(tempFile);
                    tempFile = null;
                }
            }
            return statusCode;
        } catch (InterruptedException e) {
            FileUtils.deleteQuietly(tempFile);
            Thread.currentThread().interrupt();
            throw new IllegalStateException("HTTP 文件下载被中断: " + url, e);
        } catch (IOException e) {
            FileUtils.deleteQuietly(tempFile);
            throw new UncheckedIOException("HTTP 文件下载失败: " + url, e);
        } catch (RuntimeException e) {
            FileUtils.deleteQuietly(tempFile);
            throw e;
        }
    }

    /**
     * 将查询参数编码后安全拼接到 URL 末尾（自动识别原 URL 是否已含 {@code ?} 并保留 {@code #fragment}）
     */
    public static String appendQueryParams(String url, Map<String, ?> queryParams) {
        if (StringUtils.isBlank(url) || CollectionUtils.isEmpty(queryParams)) {
            return url;
        }
        String query = buildEncodedQuery(queryParams);
        if (query.isEmpty()) {
            return url;
        }
        int hashIdx = url.indexOf('#');
        String base = hashIdx >= 0 ? url.substring(0, hashIdx) : url;
        String fragment = hashIdx >= 0 ? url.substring(hashIdx) : "";
        String separator = base.contains("?") ? (base.endsWith("?") || base.endsWith("&") ? "" : "&") : "?";
        return base + separator + query + fragment;
    }

    private static String buildEncodedQuery(Map<String, ?> params) {
        if (CollectionUtils.isEmpty(params)) {
            return "";
        }
        StringJoiner joiner = new StringJoiner("&");
        for (Map.Entry<String, ?> entry : params.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            joiner.add(CodecUtils.urlEncode(entry.getKey()) + "=" + CodecUtils.urlEncode(String.valueOf(entry.getValue())));
        }
        return joiner.toString();
    }

    private static HttpRequest.Builder newRequestBuilder(
            String url, Map<String, String> headers, Duration timeout) {
        if (StringUtils.isBlank(url)) {
            throw new IllegalArgumentException("请求 URL 不能为空");
        }
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(url.trim()))
                .timeout(timeout == null ? DEFAULT_REQUEST_TIMEOUT : timeout);
        if (CollectionUtils.isNotEmpty(headers)) {
            headers.forEach((k, v) -> {
                if (StringUtils.isNotBlank(k) && v != null) {
                    builder.header(k.trim(), v);
                }
            });
        }
        return builder;
    }

    private static boolean hasHeaderIgnoreCase(Map<String, String> headers, String headerName) {
        if (CollectionUtils.isEmpty(headers)) {
            return false;
        }
        for (String key : headers.keySet()) {
            if (key != null && key.trim().equalsIgnoreCase(headerName)) {
                return true;
            }
        }
        return false;
    }

    private static HttpResult sendString(HttpRequest request) {
        try {
            HttpResponse<InputStream> response = SHARED_CLIENT.send(
                    request, HttpResponse.BodyHandlers.ofInputStream());
            try (InputStream is = response.body()) {
                String body = readBoundedUtf8(is, DEFAULT_MAX_RESPONSE_BYTES);
                return new HttpResult(response.statusCode(), response.headers().map(), body);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("HTTP 请求被中断: " + request.uri(), e);
        } catch (IOException e) {
            throw new UncheckedIOException("HTTP 请求执行失败: " + request.uri(), e);
        }
    }

    private static String readBoundedUtf8(InputStream is, long maxBytes) throws IOException {
        if (is == null) {
            return "";
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long total = 0L;
        int n;
        while ((n = is.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) {
                throw new IllegalStateException("HTTP 响应体超过最大允许上限 (" + maxBytes + " 字节)");
            }
            out.write(buf, 0, n);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private static void writeBoundedStreamToFile(InputStream is, Path dest, long maxBytes) throws IOException {
        try (OutputStream os = Files.newOutputStream(dest)) {
            byte[] buf = new byte[8192];
            long total = 0L;
            int n;
            while ((n = is.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) {
                    throw new IllegalStateException("HTTP 下载文件超过最大允许上限 (" + maxBytes + " 字节)");
                }
                os.write(buf, 0, n);
            }
        }
    }

    /**
     * 离线可运行使用示例（使用 JDK 内置本地环回 HttpServer，无需外网依赖）
     */
    public static void main(String[] args) throws Exception {
        com.sun.net.httpserver.HttpServer server =
                com.sun.net.httpserver.HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/echo", exchange -> {
            byte[] resp = ("method=" + exchange.getRequestMethod() + ", query=" + exchange.getRequestURI().getRawQuery())
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=UTF-8");
            exchange.sendResponseHeaders(200, resp.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(resp);
            }
        });
        server.start();
        try {
            String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/echo";
            HttpResult r = get(baseUrl, Map.of("env", "demo", "q", "可信管理平台"), Map.of("X-Demo", "1"));
            System.out.println("GET status=" + r.statusCode() + ", is2xx=" + r.is2xx() + ", body=" + r.body());
            System.out.println("URL 拼接含锚点 => " + appendQueryParams("https://example.com/a#sec", Map.of("k", "v")));
        } finally {
            server.stop(0);
        }
    }
}
