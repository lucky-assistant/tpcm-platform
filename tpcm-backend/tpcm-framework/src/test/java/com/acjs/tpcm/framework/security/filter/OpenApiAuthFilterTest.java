package com.acjs.tpcm.framework.security.filter;

import com.acjs.tpcm.common.crypto.OpenApiSignUtils;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.security.annotation.OpenApiAuth;
import com.acjs.tpcm.framework.security.manager.OpenApiAppVerifier;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * {@link OpenApiAuthFilter} 安全回归测试（验证防重放 Nonce 先于 QPS 扣减、以及 chunked POST 非标准类型请求体参与签名）
 */
@ExtendWith(MockitoExtension.class)
class OpenApiAuthFilterTest {

    @Mock
    private RedisUtils redisUtils;
    @Mock
    private OpenApiAppVerifier verifier;
    @Mock
    private ObjectProvider<OpenApiAppVerifier> verifierProvider;
    @Mock
    private RequestMappingHandlerMapping handlerMapping;
    @Mock
    private ObjectProvider<RequestMappingHandlerMapping> mappingProvider;

    private OpenApiAuthFilter filter;

    static class DummyOpenController {
        @OpenApiAuth("open:demo:sync")
        @PostMapping("/open/demo/sync")
        public void sync() {
        }
    }

    @BeforeEach
    void setUp() throws Exception {
        Method method = DummyOpenController.class.getMethod("sync");
        HandlerMethod hm = new HandlerMethod(new DummyOpenController(), method);
        RequestMappingInfo info = RequestMappingInfo.paths("/open/demo/sync")
                .methods(RequestMethod.POST)
                .build();
        when(mappingProvider.getIfAvailable()).thenReturn(handlerMapping);
        when(handlerMapping.getHandlerMethods()).thenReturn(Map.of(info, hm));
        when(verifierProvider.getIfAvailable()).thenReturn(verifier);

        OpenApiAppVerifier.OpenAppSnapshot app = new OpenApiAppVerifier.OpenAppSnapshot(
                1L, "ak_test", "测试应用", "sk_secret_123456",
                null, Set.of("open:demo:sync"), 10, null, true);
        when(verifier.loadByAppKey("ak_test")).thenReturn(app);

        filter = new OpenApiAuthFilter(redisUtils, verifierProvider, mappingProvider);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldRejectReplayedNonceBeforeConsumingQpsQuota() throws Exception {
        String body = "{\"action\":\"ping\"}";
        Map<String, String> headers = OpenApiSignUtils.buildSignedHeaders(
                "ak_test", "sk_secret_123456", "POST", "/open/demo/sync", body);

        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/open/demo/sync");
        req.setServletPath("/open/demo/sync");
        req.setContentType("application/json");
        req.setContent(body.getBytes(StandardCharsets.UTF_8));
        headers.forEach(req::addHeader);

        // 模拟重放请求：Nonce 已存在
        when(redisUtils.setIfAbsent(startsWith("tpcm:openapi:nonce:ak_test:"), eq("1"), any(Duration.class)))
                .thenReturn(false);

        MockHttpServletResponse resp = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        filter.doFilter(req, resp, chain);

        assertEquals(401, resp.getStatus());
        verify(chain, never()).doFilter(any(), any());
        // 核心断言：重放包绝不能触发 QPS 计数扣减
        verify(redisUtils, never()).incrementWithWindow(anyString(), any(Duration.class));
    }

    @Test
    void shouldVerifyBodyOnChunkedPostWithNonStandardContentType() throws Exception {
        String rawPayload = "binary-or-custom-payload";
        // 用空 body 伪造签名，试图利用 chunked (contentLength == -1) + octet-stream 绕过请求体完整性校验
        Map<String, String> forgedHeaders = OpenApiSignUtils.buildSignedHeaders(
                "ak_test", "sk_secret_123456", "POST", "/open/demo/sync", "");

        MockHttpServletRequest forgedReq = new MockHttpServletRequest("POST", "/open/demo/sync") {
            @Override
            public long getContentLengthLong() {
                return -1L;
            }
        };
        forgedReq.setServletPath("/open/demo/sync");
        forgedReq.setContentType("application/octet-stream");
        forgedReq.setContent(rawPayload.getBytes(StandardCharsets.UTF_8));
        forgedHeaders.forEach(forgedReq::addHeader);

        MockHttpServletResponse forgedResp = new MockHttpServletResponse();
        FilterChain chain = mock(FilterChain.class);
        filter.doFilter(forgedReq, forgedResp, chain);

        assertEquals(401, forgedResp.getStatus(), "chunked POST 的非标准类型请求体也必须纳入验签，篡改/空体签名应拒绝");
        verify(chain, never()).doFilter(any(), any());

        // 对真实载荷签名则应通过校验
        Map<String, String> validHeaders = OpenApiSignUtils.buildSignedHeaders(
                "ak_test", "sk_secret_123456", "POST", "/open/demo/sync", rawPayload);
        MockHttpServletRequest validReq = new MockHttpServletRequest("POST", "/open/demo/sync") {
            @Override
            public long getContentLengthLong() {
                return -1L;
            }
        };
        validReq.setServletPath("/open/demo/sync");
        validReq.setContentType("application/octet-stream");
        validReq.setContent(rawPayload.getBytes(StandardCharsets.UTF_8));
        validHeaders.forEach(validReq::addHeader);

        when(redisUtils.setIfAbsent(startsWith("tpcm:openapi:nonce:ak_test:"), eq("1"), any(Duration.class)))
                .thenReturn(true);
        when(redisUtils.incrementWithWindow(eq("tpcm:openapi:qps:ak_test"), any(Duration.class)))
                .thenReturn(1L);

        MockHttpServletResponse validResp = new MockHttpServletResponse();
        filter.doFilter(validReq, validResp, chain);
        assertEquals(200, validResp.getStatus());
        verify(chain, times(1)).doFilter(any(), any());
    }
}
