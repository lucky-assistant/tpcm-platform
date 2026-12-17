package com.acjs.tpcm.framework.scheduler;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link CronUtils} 单元测试
 */
class CronUtilsTest {

    @Test
    void shouldValidateAndPreviewCronExecutions() {
        assertTrue(CronUtils.isValid(CronUtils.DAILY_AT_2AM));
        assertNull(CronUtils.getInvalidMessage(CronUtils.EVERY_5_MINUTES));

        assertFalse(CronUtils.isValid("invalid cron"));
        assertNotNull(CronUtils.getInvalidMessage("invalid cron"));
        assertNotNull(CronUtils.getInvalidMessage(""));

        List<LocalDateTime> next5 = CronUtils.getNextExecutionTimes(CronUtils.EVERY_MINUTE, 5);
        assertEquals(5, next5.size());
        assertTrue(next5.get(1).isAfter(next5.get(0)));
        assertNotNull(CronUtils.getNextExecutionTime(CronUtils.EVERY_HOUR));
    }

    @Test
    void shouldBuildValidQuartzCronExpressions() {
        assertEquals("0 30 2 * * ?", CronUtils.buildEveryDay(2, 30, 0));
        assertEquals("0 0 9 ? * MON-FRI", CronUtils.buildWorkdays(9, 0, 0));
        assertEquals("0 0 23 L * ?", CronUtils.buildLastDayOfMonth(23, 0, 0));
        // 自动去重排序
        assertEquals("0 0 8 ? * 2,4,6", CronUtils.buildEveryWeek(8, 0, 0, 6, 2, 4, 2));
        assertEquals("0 15 10 1,15 * ?", CronUtils.buildEveryMonth(10, 15, 0, 15, 1, 15));
        assertEquals("0 0 8,12,18 * * ?", CronUtils.buildMultiHoursPerDay(0, 0, 18, 8, 12, 8));
        assertEquals("0/15 * * * * ?", CronUtils.buildIntervalSeconds(15));
        assertEquals("0 0/2 * * * ?", CronUtils.buildIntervalSeconds(120));
        assertEquals("0 0 0/2 * * ?", CronUtils.buildIntervalMinutes(120));
        assertEquals("0 0 0 1/2 * ?", CronUtils.buildIntervalHours(48));

        for (String expr : List.of(
                CronUtils.buildEverySecond(),
                CronUtils.buildEveryMinuteAt(30),
                CronUtils.buildEveryHourAt(15, 0),
                CronUtils.buildEveryDay(2, 30, 0),
                CronUtils.buildWorkdays(9, 0, 0),
                CronUtils.buildLastDayOfMonth(23, 0, 0),
                CronUtils.buildEveryWeek(8, 0, 0, 2, 6),
                CronUtils.buildEveryMonth(10, 0, 0, 1, 15),
                CronUtils.buildMultiHoursPerDay(0, 0, 8, 20),
                CronUtils.buildIntervalSeconds(30),
                CronUtils.buildIntervalMinutes(10),
                CronUtils.buildIntervalHours(4),
                CronUtils.buildIntervalDays(3))) {
            assertTrue(CronUtils.isValid(expr), "生成的 Cron 必须通过 Quartz 语法校验: " + expr);
        }

        // 非法区间与无法精确表达的间隔应明确拒绝
        assertThrows(IllegalArgumentException.class, () -> CronUtils.buildEveryDay(25, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> CronUtils.buildIntervalSeconds(90));
        assertThrows(IllegalArgumentException.class, () -> CronUtils.buildIntervalDays(32));
    }
}
