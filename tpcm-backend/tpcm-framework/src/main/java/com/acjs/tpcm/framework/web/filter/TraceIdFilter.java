package com.acjs.tpcm.framework.web.filter;

import com.acjs.tpcm.common.model.ApiResult;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * 全链路请求追踪码（traceId）入口过滤器（最高优先级）
 * <p>
 * 每次 HTTP 请求进入后端时自动分配唯一 16 位追踪码（若网关已传入合法的 X-Trace-Id 则继承），
 * 写入 SLF4J {@link MDC} 并回写响应头 {@code X-Trace-Id}，请求结束后强制清理防止 Tomcat 线程复用污染。
 * </p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    public static final String HEADER_TRACE_ID = "X-Trace-Id";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String incoming = request.getHeader(HEADER_TRACE_ID);
        String sanitized = (incoming != null && !incoming.isBlank() && incoming.length() <= 64)
                ? incoming.trim().replaceAll("[^a-zA-Z0-9_-]", "")
                : "";
        String traceId = !sanitized.isEmpty()
                ? sanitized
                : UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        try {
            MDC.put(ApiResult.TRACE_ID_KEY, traceId);
            response.setHeader(HEADER_TRACE_ID, traceId);
            filterChain.doFilter(request, response);
        } finally {
            MDC.remove(ApiResult.TRACE_ID_KEY);
        }
    }
}
