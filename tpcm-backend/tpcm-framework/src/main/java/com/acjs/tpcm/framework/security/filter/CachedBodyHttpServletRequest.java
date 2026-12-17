package com.acjs.tpcm.framework.security.filter;

import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.framework.web.utils.XssCleanerUtils;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 支持重复读取非文件请求体的轻量级请求包装器
 * <p>
 * 为什么需要它：
 * 1. Servlet 原生 {@code InputStream} 只能被读取一次，第三方验签过滤器 {@link OpenApiAuthFilter}
 *    读取 JSON / Form / Text / XML 请求体计算 SM3 摘要后，需保证后续 Controller 的 {@code @RequestBody} 与 {@code @RequestParam} 仍可正常读取；
 * 2. 内置单请求体最大 2MB 字节上限防 OOM，且对 {@code multipart/*} 文件上传流明确不启用；
 * 3. 对 {@code application/x-www-form-urlencoded} 表单请求额外解析体参数并与 Query 参数合并，避免消耗流后容器不再解析表单字段。
 * </p>
 */
public class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {

    private static final int MAX_CACHED_BODY_BYTES = 2 * 1024 * 1024;

    private final byte[] cachedBodyBytes;
    private final Map<String, String[]> mergedFormParams;

    public CachedBodyHttpServletRequest(HttpServletRequest request) throws IOException {
        super(request);
        this.cachedBodyBytes = readBoundedBytes(request.getInputStream(), MAX_CACHED_BODY_BYTES);
        String ct = request.getContentType();
        if (ct != null && ct.toLowerCase().contains("application/x-www-form-urlencoded")) {
            this.mergedFormParams = buildMergedFormParameters(request.getQueryString(), this.cachedBodyBytes);
        } else {
            this.mergedFormParams = null;
        }
    }

    private static byte[] readBoundedBytes(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int total = 0;
        int n;
        while ((n = in.read(buffer)) != -1) {
            total += n;
            if (total > maxBytes) {
                throw new BizException("请求体超过最大允许长度（2MB）");
            }
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private static Map<String, String[]> buildMergedFormParameters(String queryString, byte[] bodyBytes) {
        Map<String, List<String>> acc = new LinkedHashMap<>();
        parseUrlEncodedInto(queryString, acc);
        parseUrlEncodedInto(new String(bodyBytes, StandardCharsets.UTF_8), acc);
        Map<String, String[]> result = new LinkedHashMap<>(acc.size());
        acc.forEach((k, v) -> result.put(k, v.toArray(new String[0])));
        return Collections.unmodifiableMap(result);
    }

    private static void parseUrlEncodedInto(String encoded, Map<String, List<String>> target) {
        if (encoded == null || encoded.isBlank()) {
            return;
        }
        for (String pair : encoded.split("&")) {
            if (pair.isEmpty()) {
                continue;
            }
            int idx = pair.indexOf('=');
            String rawKey = (idx >= 0) ? pair.substring(0, idx) : pair;
            String rawVal = (idx >= 0) ? pair.substring(idx + 1) : "";
            try {
                String key = URLDecoder.decode(rawKey, StandardCharsets.UTF_8);
                String val = XssCleanerUtils.clean(URLDecoder.decode(rawVal, StandardCharsets.UTF_8));
                target.computeIfAbsent(key, k -> new ArrayList<>()).add(val);
            } catch (IllegalArgumentException ex) {
                throw new BizException("表单请求参数包含非法的 URL 百分号编码");
            }
        }
    }

    public String getCachedBodyString() {
        return new String(cachedBodyBytes, StandardCharsets.UTF_8);
    }

    @Override
    public String getParameter(String name) {
        if (mergedFormParams != null) {
            String[] values = mergedFormParams.get(name);
            return (values != null && values.length > 0) ? values[0] : null;
        }
        return super.getParameter(name);
    }

    @Override
    public String[] getParameterValues(String name) {
        if (mergedFormParams != null) {
            String[] values = mergedFormParams.get(name);
            return values == null ? null : values.clone();
        }
        return super.getParameterValues(name);
    }

    @Override
    public Map<String, String[]> getParameterMap() {
        if (mergedFormParams != null) {
            return mergedFormParams;
        }
        return super.getParameterMap();
    }

    @Override
    public Enumeration<String> getParameterNames() {
        if (mergedFormParams != null) {
            return Collections.enumeration(mergedFormParams.keySet());
        }
        return super.getParameterNames();
    }

    @Override
    public ServletInputStream getInputStream() {
        final ByteArrayInputStream byteStream = new ByteArrayInputStream(cachedBodyBytes);
        return new ServletInputStream() {
            @Override
            public boolean isFinished() {
                return byteStream.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener listener) {
            }

            @Override
            public int read() {
                return byteStream.read();
            }
        };
    }

    @Override
    public BufferedReader getReader() {
        return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
    }
}
