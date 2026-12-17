package com.acjs.tpcm.framework.security;

import com.acjs.tpcm.framework.security.filter.CachedBodyHttpServletRequest;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link CachedBodyHttpServletRequest} 表单参数保留与可重复读请求体回归测试
 */
class CachedBodyHttpServletRequestTest {

    @Test
    void shouldPreserveFormAndQueryParametersAfterCachingBody() throws Exception {
        MockHttpServletRequest raw = new MockHttpServletRequest("POST", "/tpcm/v1/open/ping");
        raw.setContentType("application/x-www-form-urlencoded;charset=UTF-8");
        raw.setQueryString("tag=q1&source=query");
        byte[] body = "tag=b1&name=%E5%BC%A0%E4%B8%89".getBytes(StandardCharsets.UTF_8);
        raw.setContent(body);

        CachedBodyHttpServletRequest wrapped = new CachedBodyHttpServletRequest(raw);

        assertEquals("tag=b1&name=%E5%BC%A0%E4%B8%89", wrapped.getCachedBodyString());
        assertEquals("query", wrapped.getParameter("source"));
        assertEquals("张三", wrapped.getParameter("name"));
        assertArrayEquals(new String[]{"q1", "b1"}, wrapped.getParameterValues("tag"));
        // 请求体可再次通过 InputStream 完整读取
        assertEquals("tag=b1&name=%E5%BC%A0%E4%B8%89",
                new String(wrapped.getInputStream().readAllBytes(), StandardCharsets.UTF_8));
    }
}
