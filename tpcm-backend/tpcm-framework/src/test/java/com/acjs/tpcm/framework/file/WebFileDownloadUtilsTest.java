package com.acjs.tpcm.framework.file;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link WebFileDownloadUtils} 单元测试（验证 RFC 5987 中文头、防嗅探头与流写出）
 */
class WebFileDownloadUtilsTest {

    @Test
    void shouldApplyRfc5987HeadersAndWriteStream() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        byte[] content = "测试导出内容".getBytes(StandardCharsets.UTF_8);

        WebFileDownloadUtils.writeStream(response, new ByteArrayInputStream(content), "用户台账 2026.xlsx");

        assertEquals("nosniff", response.getHeader("X-Content-Type-Options"));
        String exposeHeaders = response.getHeader("Access-Control-Expose-Headers");
        assertNotNull(exposeHeaders);
        assertTrue(exposeHeaders.contains("Content-Disposition"));
        assertTrue(exposeHeaders.contains("X-Trace-Id"));
        String disposition = response.getHeader("Content-Disposition");
        assertNotNull(disposition);
        assertTrue(disposition.contains("filename*=UTF-8''"));
        assertTrue(disposition.contains("%202026.xlsx"));
        assertArrayEquals(content, response.getContentAsByteArray());
    }

    @Test
    void shouldValidateNullStreamBeforeWritingHeaders() {
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThrows(NullPointerException.class, () -> WebFileDownloadUtils.writeStream(response, null, "empty.xlsx"));
        assertNull(response.getHeader("Content-Disposition"));
    }
}
