package com.acjs.tpcm.common.utils;

import com.acjs.tpcm.common.sensitive.Sensitive;
import com.acjs.tpcm.common.sensitive.SensitiveStrategy;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link DesensitizeUtils} 与 {@link Sensitive} 注解序列化脱敏单元测试
 */
class DesensitizeAndSensitiveTest {

    static class DemoVO {
        @Sensitive(SensitiveStrategy.PHONE)
        public String phone = "13812345678";

        @Sensitive(SensitiveStrategy.BANK_CARD)
        public String bankCard = "6222021234567890";

        @Sensitive(SensitiveStrategy.EMAIL)
        public String email = "admin@tpcm.local";

        @Sensitive(SensitiveStrategy.IPV4)
        public String ip = "192.168.10.25";
    }

    @Test
    void shouldMaskSensitiveStringsDirectly() {
        assertEquals("138****5678", DesensitizeUtils.phone("13812345678"));
        assertEquals("010-****1234", DesensitizeUtils.fixedPhone("010-88881234"));
        assertEquals("z****@example.com", DesensitizeUtils.email("zhang@example.com"));
        assertEquals("1101**********123X", DesensitizeUtils.idCard("11010519900307123X"));
        assertEquals("6222********7890", DesensitizeUtils.bankCard("6222021234567890"));
        assertEquals("欧**", DesensitizeUtils.chineseName("欧阳修"));
        assertEquals("北京市海淀区******", DesensitizeUtils.address("北京市海淀区中关村南大街1号"));
        assertEquals("京A***88", DesensitizeUtils.carLicense("京A88888"));
        assertEquals("192.168.*.*", DesensitizeUtils.ipv4("192.168.1.99"));
        assertEquals("sk_9******3210", DesensitizeUtils.secret("sk_9f8e7d6c5b4a3210"));
        assertEquals("******", DesensitizeUtils.secret("short"));
    }

    @Test
    void shouldAutoMaskFieldsDuringJsonSerialization() {
        String json = JsonUtils.toJson(new DemoVO());
        assertTrue(json.contains("\"phone\":\"138****5678\""));
        assertTrue(json.contains("\"bankCard\":\"6222********7890\""));
        assertTrue(json.contains("\"email\":\"a****@tpcm.local\""));
        assertTrue(json.contains("\"ip\":\"192.168.*.*\""));
    }
}
