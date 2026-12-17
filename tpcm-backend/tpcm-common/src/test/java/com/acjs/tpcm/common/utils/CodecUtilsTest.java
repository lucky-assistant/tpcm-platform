package com.acjs.tpcm.common.utils;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link CodecUtils} 单元测试
 */
class CodecUtilsTest {

    @Test
    void shouldEncodeAndDecodeBase64HexUrlAndHtml() {
        String raw = "TPCM 编码测试+/= & <script>";

        String b64 = CodecUtils.base64Encode(raw);
        assertEquals(raw, CodecUtils.base64DecodeToString(b64));

        String b64Url = CodecUtils.base64UrlEncode(raw);
        assertFalse(b64Url.contains("="));
        assertFalse(b64Url.contains("+"));
        assertFalse(b64Url.contains("/"));
        assertEquals(raw, CodecUtils.base64UrlDecodeToString(b64Url));

        byte[] rawBytes = raw.getBytes(StandardCharsets.UTF_8);
        String hex = CodecUtils.hexEncode(rawBytes);
        assertArrayEquals(rawBytes, CodecUtils.hexDecode(hex));

        String urlEnc = CodecUtils.urlEncode("中文 文件.xlsx");
        assertTrue(urlEnc.contains("%20"));
        assertEquals("中文 文件.xlsx", CodecUtils.urlDecode(urlEnc));

        String escaped = CodecUtils.escapeHtml("<a href=\"x\">a & 'b'</a>");
        assertEquals("&lt;a href=&quot;x&quot;&gt;a &amp; &#39;b&#39;&lt;/a&gt;", escaped);
        assertEquals("<a href=\"x\">a & 'b'</a>", CodecUtils.unescapeHtml(escaped));
    }
}
