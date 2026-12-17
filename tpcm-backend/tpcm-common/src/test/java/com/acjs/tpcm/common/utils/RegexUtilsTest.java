package com.acjs.tpcm.common.utils;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link RegexUtils} 单元测试（正则校验 + 18 位身份证校验码/日期真伪 + 银行卡 Luhn 校验）
 */
class RegexUtilsTest {

    @Test
    void shouldValidateCommonFormats() {
        assertTrue(RegexUtils.isMobile("13812345678"));
        assertFalse(RegexUtils.isMobile("12812345678"));
        assertTrue(RegexUtils.isEmail("user.name+1@tpcm.local"));
        assertFalse(RegexUtils.isEmail("invalid-email"));
        assertTrue(RegexUtils.isUsername("admin_01"));
        assertTrue(RegexUtils.isUsername("john.doe-01"));
        assertFalse(RegexUtils.isUsername("1admin"));
        assertTrue(RegexUtils.isStrongPassword("Trust@14723"));
        assertFalse(RegexUtils.isStrongPassword("Admin123456"));
        assertFalse(RegexUtils.isStrongPassword("Keyst one@2026"));
        assertTrue(RegexUtils.isIpv4("10.20.30.40"));
        assertTrue(RegexUtils.isHttpUrl("https://example.com:8443/api/ping"));
        assertTrue(RegexUtils.isChineseOnly("通用脚手架"));
        assertFalse(RegexUtils.isChineseOnly("通用123"));
        assertTrue(RegexUtils.isDigitsOnly("20261209"));
        assertTrue(RegexUtils.isUscc("91110000100000001X"));
    }

    @Test
    void shouldValidateIdCard18ChecksumAndBirthDate() {
        // 标准测试身份证号（校验码正确）
        assertTrue(RegexUtils.isValidIdCard18("11010519491231002X"));
        // 篡改最后一位校验码
        assertFalse(RegexUtils.isValidIdCard18("110105194912310029"));
        // 非法闰日 2023-02-29
        assertFalse(RegexUtils.isValidIdCard18("11010520230229002X"));
    }

    @Test
    void shouldValidateBankCardLuhn() {
        assertTrue(RegexUtils.isBankCardLuhn("6222021001112223331"));
        assertFalse(RegexUtils.isBankCardLuhn("6222021001112223332"));
        assertFalse(RegexUtils.isBankCardLuhn("12345"));
    }

    @Test
    void shouldEnforceBalancedStrongPasswordPolicy() {
        // 合法强口令（8~32 位可见 ASCII，四类字符全齐且不包含登录账号）
        assertTrue(RegexUtils.isStrongPassword("Ops@2026"));
        assertTrue(RegexUtils.isStrongPassword("Trust@14723"));
        assertTrue(RegexUtils.isStrongPassword("Admin@123456", "zhangsan"));
        assertNull(RegexUtils.checkStrongPassword("Ops@2026", "zhangsan"));

        // 1. 长度边界：7 位拒绝，33 位拒绝
        assertFalse(RegexUtils.isStrongPassword("Op@2026"));
        assertFalse(RegexUtils.isStrongPassword("Ab1@" + "x".repeat(29)));

        // 2. 四类字符缺一不可，且禁止空白与非 ASCII（如中文冒充特殊字符）
        assertFalse(RegexUtils.isStrongPassword("trust@14723")); // 缺大写
        assertFalse(RegexUtils.isStrongPassword("TRUST@14723")); // 缺小写
        assertFalse(RegexUtils.isStrongPassword("Trust@Abc"));  // 缺数字
        assertFalse(RegexUtils.isStrongPassword("Trust14723"));  // 缺特殊符号
        assertFalse(RegexUtils.isStrongPassword("Keyst one@2026")); // 含空格
        assertFalse(RegexUtils.isStrongPassword("Trust14723中")); // 中文不得冒充特殊符号

        // 3. 禁止包含登录账号（忽略大小写，长度 >= 3 时生效）
        assertFalse(RegexUtils.isStrongPassword("Admin@123456", "admin"));
        assertFalse(RegexUtils.isStrongPassword("MyZhangSan@29", "zhangsan"));
        assertNotNull(RegexUtils.checkStrongPassword("MyZhangSan@29", "zhangsan"));
    }
}
