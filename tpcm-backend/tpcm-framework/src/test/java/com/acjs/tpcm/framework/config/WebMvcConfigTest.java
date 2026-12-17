package com.acjs.tpcm.framework.config;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link WebMvcConfig} 全局 GET/Form 日期时间入参转换器单元测试
 */
class WebMvcConfigTest {

    private final WebMvcConfig config = new WebMvcConfig();

    @Test
    void shouldConvertDateTimeDateAndTimeStrings() {
        var dtConverter = config.stringToLocalDateTimeConverter();
        assertEquals(LocalDateTime.of(2026, 12, 9, 18, 30, 0), dtConverter.convert("2026-12-09 18:30:00"));
        assertEquals(LocalDateTime.of(2026, 12, 9, 18, 30, 0), dtConverter.convert("2026-12-09T18:30:00"));
        assertEquals(LocalDateTime.of(2026, 12, 9, 0, 0, 0), dtConverter.convert("2026-12-09"));
        assertNull(dtConverter.convert("   "));

        var dConverter = config.stringToLocalDateConverter();
        assertEquals(LocalDate.of(2026, 12, 9), dConverter.convert("2026-12-09"));
        assertEquals(LocalDate.of(2026, 12, 9), dConverter.convert("20261209"));

        var tConverter = config.stringToLocalTimeConverter();
        assertEquals(LocalTime.of(9, 15, 30), tConverter.convert("09:15:30"));
    }
}
