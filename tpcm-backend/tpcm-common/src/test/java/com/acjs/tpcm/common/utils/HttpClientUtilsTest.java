package com.acjs.tpcm.common.utils;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link HttpClientUtils} 离线单元测试（内置临时本地回环 HttpServer，零外网依赖）
 */
class HttpClientUtilsTest {

    private static HttpServer server;
    private static String baseUrl;

    @BeforeAll
    static void startLocalServer() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/echo", exchange -> {
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            String customHeader = exchange.getRequestHeaders().getFirst("X-Custom");
            String resp = exchange.getRequestMethod() + "|" + exchange.getRequestURI().getRawQuery()
                    + "|" + customHeader + "|" + reqBody;
            byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("X-Resp-Tag", "tpcm-ok");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.createContext("/file", exchange -> {
            byte[] bytes = "FILE-BINARY-CONTENT".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.createContext("/missing", exchange -> {
            byte[] bytes = "<html>404 Not Found</html>".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(404, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterAll
    static void stopLocalServer() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void shouldExecuteGetPostPutDeleteAndDownload(@TempDir Path tempDir) {
        HttpClientUtils.HttpResult getRes = HttpClientUtils.get(
                baseUrl + "/echo", Map.of("k", "v 1"), Map.of("X-Custom", "h1"), Duration.ofSeconds(5));
        assertTrue(getRes.is2xx());
        assertEquals("tpcm-ok", getRes.firstHeader("x-resp-tag"));
        assertTrue(getRes.body().startsWith("GET|k=v%201|h1|"));

        HttpClientUtils.HttpResult postRes = HttpClientUtils.postJson(
                baseUrl + "/echo", "{\"ok\":true}", Map.of("X-Custom", "h2"), Duration.ofSeconds(5));
        assertEquals("POST|null|h2|{\"ok\":true}", postRes.body());

        HttpClientUtils.HttpResult formRes = HttpClientUtils.postForm(
                baseUrl + "/echo", Map.of("a", "1"), null, Duration.ofSeconds(5));
        assertTrue(formRes.body().endsWith("|a=1"));

        HttpClientUtils.HttpResult putRes = HttpClientUtils.putJson(
                baseUrl + "/echo", "{\"u\":1}", null, Duration.ofSeconds(5));
        assertTrue(putRes.body().startsWith("PUT|"));

        HttpClientUtils.HttpResult delRes = HttpClientUtils.delete(
                baseUrl + "/echo", null, Duration.ofSeconds(5));
        assertTrue(delRes.body().startsWith("DELETE|"));

        Path downloaded = tempDir.resolve("downloaded.txt");
        int status = HttpClientUtils.downloadToFile(baseUrl + "/file", null, downloaded, Duration.ofSeconds(5));
        assertEquals(200, status);
        assertEquals("FILE-BINARY-CONTENT", FileUtils.readString(downloaded));

        // 远端返回 404 时不得污染或覆盖本地已有文件
        int notFoundStatus = HttpClientUtils.downloadToFile(baseUrl + "/missing", null, downloaded, Duration.ofSeconds(5));
        assertEquals(404, notFoundStatus);
        assertEquals("FILE-BINARY-CONTENT", FileUtils.readString(downloaded));

        Path notCreated = tempDir.resolve("should_not_exist.txt");
        assertEquals(404, HttpClientUtils.downloadToFile(baseUrl + "/missing", null, notCreated, Duration.ofSeconds(5)));
        assertFalse(java.nio.file.Files.exists(notCreated));
    }
}
