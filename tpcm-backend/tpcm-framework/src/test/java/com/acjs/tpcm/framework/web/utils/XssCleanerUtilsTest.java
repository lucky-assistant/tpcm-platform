package com.acjs.tpcm.framework.web.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link XssCleanerUtils} 单元测试
 */
class XssCleanerUtilsTest {

    @Test
    void shouldStripDangerousPayloadsAndPreserveLegitimateMathText() {
        assertNull(XssCleanerUtils.clean(null));
        assertEquals("a < b && c > d", XssCleanerUtils.clean("a < b && c > d"));
        assertEquals("hello", XssCleanerUtils.clean("<script>alert(1)</script>hello"));
        // 嵌套重组绕过载荷必须被彻底清洗
        assertEquals("ok", XssCleanerUtils.clean("<scr<script>ipt>alert(1)</scr</script>ipt>ok"));
        assertFalse(XssCleanerUtils.clean("<img src=x onerror='alert(1)'>").toLowerCase().contains("onerror"));
        assertFalse(XssCleanerUtils.clean("javascript:alert(1)").toLowerCase().contains("javascript:"));
        // data:text/html, 伪协议与超过 5 层嵌套绕过必须彻底清洗
        assertFalse(XssCleanerUtils.clean("data:text/html,<script>alert(1)</script>").toLowerCase().contains("data:text/html"));
        String deepNested = "<scr".repeat(8) + "<script>" + "ipt>".repeat(8) + "safe";
        assertFalse(XssCleanerUtils.clean(deepNested).toLowerCase().contains("<script"));
        // 合法业务参数（含 online/only/once/one）绝不可误伤
        String bizQuery = "status=1&online=true&only=1&once=yes&one=2";
        assertEquals(bizQuery, XssCleanerUtils.clean(bizQuery));
    }
}
