package com.acjs.tpcm.common.utils;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link StringUtils} 单元测试
 */
class StringUtilsTest {

    @Test
    void shouldCheckBlankAndDefaults() {
        assertTrue(StringUtils.isEmpty(null));
        assertTrue(StringUtils.isEmpty(""));
        assertFalse(StringUtils.isEmpty(" "));
        assertTrue(StringUtils.isBlank("  \t\n "));
        assertFalse(StringUtils.isBlank("a"));
        assertEquals("fallback", StringUtils.defaultIfBlank("   ", "fallback"));
        assertEquals("ok", StringUtils.defaultIfBlank("ok", "fallback"));
        assertNull(StringUtils.trimToNull("   "));
        assertEquals("abc", StringUtils.trimToNull(" abc "));
        assertEquals("", StringUtils.trimToEmpty(null));
        assertTrue(StringUtils.equalsIgnoreCase("AbC", "abc"));
    }

    @Test
    void shouldConvertCaseTruncatePadAndFormat() {
        assertEquals("user_account_name", StringUtils.camelToSnake("userAccountName"));
        assertEquals("userAccountName", StringUtils.snakeToCamel("user_account_name"));
        assertEquals("Tpcm", StringUtils.capitalize("tpcm"));
        assertEquals("tpcm", StringUtils.uncapitalize("Tpcm"));

        assertEquals("abcde...", StringUtils.truncate("abcdefgh", 5, "..."));
        assertEquals("abc", StringUtils.truncate("abc", 5, "..."));
        assertEquals("bc", StringUtils.safeSubstring("abcd", 1, 3));
        assertEquals("abcd", StringUtils.safeSubstring("abcd", -5, 99));

        assertEquals("000042", StringUtils.leftPad("42", 6, '0'));
        assertEquals("42    ", StringUtils.rightPad("42", 6, ' '));
        assertEquals("users", StringUtils.removePrefix("/tpcm/users", "/tpcm/"));
        assertEquals("report", StringUtils.removeSuffix("report.pdf", ".pdf"));

        assertEquals(List.of("a", "b", "c"), StringUtils.splitTrim(" a , b , , c ", ","));
        assertEquals("a|b|c", StringUtils.join(List.of("a", "b", "c"), "|"));
        assertEquals("用户[admin]第3次尝试", StringUtils.format("用户[{}]第{}次尝试", "admin", 3));
        // 占位符极端边界：参数本身含 {} 不二次替换、参数含 null、参数多于/少于占位符、模板含 % 均不抛异常
        assertEquals("a={}, b=x", StringUtils.format("a={}, b={}", "{}", "x"));
        assertEquals("id=null", StringUtils.format("id={}", (Object) null));
        assertEquals("a=1, b={}", StringUtils.format("a={}, b={}", 1));
        assertEquals("a=1", StringUtils.format("a={}", 1, 2, 3));
        assertEquals("折扣不能超过50%，当前60%", StringUtils.format("折扣不能超过50%，当前{}%", 60));
        assertEquals("{{X}}", StringUtils.format("{{{}}}", "X"));
        assertEquals("a={}", StringUtils.format("a={}", (Object[]) null));
    }
}
