package com.acjs.tpcm.framework.web.filter;
import com.acjs.tpcm.framework.web.utils.XssCleanerUtils;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 全局表单与 URL 查询参数 XSS 清洗过滤器（明确跳过文件上传与文件下载二进制流！）
 * <p>
 * 分工说明：
 * 1. 跳过 {@code multipart/*} 上传请求及路径包含 {@code /download} 或 {@code /export} 的下载/导出请求，避免干扰二进制流；
 * 2. 对 URL Query 参数与普通表单参数通过包装器自动调用 {@link XssCleanerUtils#clean}；
 * 3. 对 {@code application/json} 请求体中的字符串属性，交由 {@link com.acjs.tpcm.framework.config.WebSerializationConfig}
 *    中的字段级反序列化器精准处理，绝不破坏 JSON 结构。
 * </p>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class XssFilter extends OncePerRequestFilter {

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String contentType = request.getContentType();
        if (contentType != null && contentType.toLowerCase(Locale.ROOT).startsWith("multipart/")) {
            return true;
        }
        String path = request.getServletPath();
        return path != null && (path.contains("/download") || path.contains("/export"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        filterChain.doFilter(new XssParamRequestWrapper(request), response);
    }

    private static class XssParamRequestWrapper extends HttpServletRequestWrapper {
        XssParamRequestWrapper(HttpServletRequest request) {
            super(request);
        }

        @Override
        public String getParameter(String name) {
            return XssCleanerUtils.clean(super.getParameter(name));
        }

        @Override
        public String[] getParameterValues(String name) {
            String[] values = super.getParameterValues(name);
            if (values == null) {
                return null;
            }
            String[] cleaned = new String[values.length];
            for (int i = 0; i < values.length; i++) {
                cleaned[i] = XssCleanerUtils.clean(values[i]);
            }
            return cleaned;
        }

        @Override
        public Map<String, String[]> getParameterMap() {
            Map<String, String[]> rawMap = super.getParameterMap();
            if (rawMap == null || rawMap.isEmpty()) {
                return rawMap;
            }
            Map<String, String[]> cleanedMap = new LinkedHashMap<>(rawMap.size());
            for (Map.Entry<String, String[]> entry : rawMap.entrySet()) {
                String[] vals = entry.getValue();
                if (vals != null) {
                    String[] c = new String[vals.length];
                    for (int i = 0; i < vals.length; i++) {
                        c[i] = XssCleanerUtils.clean(vals[i]);
                    }
                    cleanedMap.put(entry.getKey(), c);
                }
            }
            return cleanedMap;
        }
    }
}
