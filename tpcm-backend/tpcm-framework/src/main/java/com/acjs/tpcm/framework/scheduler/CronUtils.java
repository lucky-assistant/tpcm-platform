package com.acjs.tpcm.framework.scheduler;

import com.acjs.tpcm.common.utils.DateTimeUtils;
import org.quartz.CronExpression;

import java.text.ParseException;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Quartz Cron 表达式校验与执行计划预览工具类
 * <p>
 * 直接基于 {@link org.quartz.CronExpression} 封装，确保校验规则与 Quartz 6/7 位语法（含 {@code ? / L / W / #}）100% 一致。
 * </p>
 */
public final class CronUtils {

    /** 每分钟第 0 秒执行 */
    public static final String EVERY_MINUTE = "0 * * * * ?";
    /** 每 5 分钟执行一次 */
    public static final String EVERY_5_MINUTES = "0 0/5 * * * ?";
    /** 每小时整点执行 */
    public static final String EVERY_HOUR = "0 0 * * * ?";
    /** 每天凌晨 02:00 执行 */
    public static final String DAILY_AT_2AM = "0 0 2 * * ?";
    /** 每周一凌晨 03:00 执行 */
    public static final String WEEKLY_MON_3AM = "0 0 3 ? * MON";
    /** 每月 1 号凌晨 03:00 执行 */
    public static final String MONTHLY_1ST_3AM = "0 0 3 1 * ?";

    private CronUtils() {
    }

    /**
     * 校验 Cron 表达式是否符合 Quartz 规范
     */
    public static boolean isValid(String cronExpression) {
        return cronExpression != null && CronExpression.isValidExpression(cronExpression.trim());
    }

    /**
     * 返回 Cron 表达式具体的语法错误原因；若表达式合法则返回 {@code null}
     */
    public static String getInvalidMessage(String cronExpression) {
        if (cronExpression == null || cronExpression.isBlank()) {
            return "Cron 表达式不能为空";
        }
        try {
            new CronExpression(cronExpression.trim());
            return null;
        } catch (ParseException e) {
            return e.getMessage();
        }
    }

    /**
     * 计算指定 Cron 表达式从当前时刻起的下一次触发时间
     */
    public static LocalDateTime getNextExecutionTime(String cronExpression) {
        List<LocalDateTime> list = getNextExecutionTimes(cronExpression, 1);
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 计算指定 Cron 表达式未来 N 次预计触发时间（常用于管理后台预览执行计划，单次上限 50 条）
     */
    public static List<LocalDateTime> getNextExecutionTimes(String cronExpression, int count) {
        if (!isValid(cronExpression) || count <= 0) {
            return Collections.emptyList();
        }
        int safeCount = Math.min(count, 50);
        try {
            CronExpression expr = new CronExpression(cronExpression.trim());
            List<LocalDateTime> result = new ArrayList<>(safeCount);
            Date cursor = new Date();
            for (int i = 0; i < safeCount; i++) {
                Date next = expr.getNextValidTimeAfter(cursor);
                if (next == null) {
                    break;
                }
                result.add(DateTimeUtils.fromLegacyDate(next));
                cursor = next;
            }
            return result;
        } catch (ParseException e) {
            return Collections.emptyList();
        }
    }

    // ========================================================================
    // 常用 Quartz 6 位 Cron 表达式语义化构建器（自动保证日/周互斥 ? 与有序去重）
    // ========================================================================

    /** 每秒执行一次 */
    public static String buildEverySecond() {
        return "* * * * * ?";
    }

    /** 每分钟的指定秒执行（second: 0~59） */
    public static String buildEveryMinuteAt(int second) {
        checkRange(second, 0, 59, "秒数");
        return second + " * * * * ?";
    }

    /** 每小时的指定分、秒执行 */
    public static String buildEveryHourAt(int minute, int second) {
        checkRange(minute, 0, 59, "分钟");
        checkRange(second, 0, 59, "秒数");
        return second + " " + minute + " * * * ?";
    }

    /** 每天固定时分秒执行 */
    public static String buildEveryDay(int hour, int minute, int second) {
        checkHms(hour, minute, second);
        return second + " " + minute + " " + hour + " * * ?";
    }

    /** 每个工作日（周一至周五）固定时分秒执行 */
    public static String buildWorkdays(int hour, int minute, int second) {
        checkHms(hour, minute, second);
        return second + " " + minute + " " + hour + " ? * MON-FRI";
    }

    /** 每月最后一天（L）固定时分秒执行 */
    public static String buildLastDayOfMonth(int hour, int minute, int second) {
        checkHms(hour, minute, second);
        return second + " " + minute + " " + hour + " L * ?";
    }

    /**
     * 每周指定星期几固定时间执行（Quartz 规范：1=周日, 2=周一 ... 7=周六，自动去重排序）
     */
    public static String buildEveryWeek(int hour, int minute, int second, int... weeks) {
        checkHms(hour, minute, second);
        if (weeks == null || weeks.length == 0) {
            throw new IllegalArgumentException("星期数组不能为空");
        }
        String weekList = IntStream.of(weeks)
                .peek(w -> checkRange(w, 1, 7, "星期(1=周日..7=周六)"))
                .distinct()
                .sorted()
                .mapToObj(String::valueOf)
                .collect(Collectors.joining(","));
        return second + " " + minute + " " + hour + " ? * " + weekList;
    }

    /**
     * 每月指定日期固定时间执行（days: 1~31，自动去重排序）
     */
    public static String buildEveryMonth(int hour, int minute, int second, int... days) {
        checkHms(hour, minute, second);
        if (days == null || days.length == 0) {
            throw new IllegalArgumentException("日期数组不能为空");
        }
        String dayList = IntStream.of(days)
                .peek(d -> checkRange(d, 1, 31, "日期"))
                .distinct()
                .sorted()
                .mapToObj(String::valueOf)
                .collect(Collectors.joining(","));
        return second + " " + minute + " " + hour + " " + dayList + " * ?";
    }

    /**
     * 每天多个固定整点时间执行（自动去重排序）
     */
    public static String buildMultiHoursPerDay(int minute, int second, int... hours) {
        checkRange(minute, 0, 59, "分钟");
        checkRange(second, 0, 59, "秒数");
        if (hours == null || hours.length == 0) {
            throw new IllegalArgumentException("小时数组不能为空");
        }
        String hourList = IntStream.of(hours)
                .peek(h -> checkRange(h, 0, 23, "小时"))
                .distinct()
                .sorted()
                .mapToObj(String::valueOf)
                .collect(Collectors.joining(","));
        return second + " " + minute + " " + hourList + " * * ?";
    }

    /**
     * 固定秒间隔执行（1~59 秒；>=60 秒且整除 60 时自动升级为分钟间隔，否则建议使用 FIXED_RATE 触发器）
     */
    public static String buildIntervalSeconds(int intervalSeconds) {
        if (intervalSeconds <= 0) {
            throw new IllegalArgumentException("秒间隔必须大于 0");
        }
        if (intervalSeconds == 1) {
            return buildEverySecond();
        }
        if (intervalSeconds < 60) {
            return "0/" + intervalSeconds + " * * * * ?";
        }
        if (intervalSeconds % 60 == 0) {
            return buildIntervalMinutes(intervalSeconds / 60);
        }
        throw new IllegalArgumentException("超过 59 秒且无法整除 60 的间隔无法用单条 Cron 精确表达，请改用 FIXED_RATE 触发模式");
    }

    /**
     * 固定分钟间隔执行（1~59 分；>=60 分且整除 60 时自动升级为小时间隔）
     */
    public static String buildIntervalMinutes(int intervalMinutes) {
        if (intervalMinutes <= 0) {
            throw new IllegalArgumentException("分钟间隔必须大于 0");
        }
        if (intervalMinutes < 60) {
            return "0 0/" + intervalMinutes + " * * * ?";
        }
        if (intervalMinutes % 60 == 0) {
            return buildIntervalHours(intervalMinutes / 60);
        }
        throw new IllegalArgumentException("超过 59 分钟且无法整除 60 的间隔无法用单条 Cron 精确表达，请改用 FIXED_RATE 触发模式");
    }

    /**
     * 固定小时间隔执行（1~23 小时；>=24 且整除 24 时自动升级为天间隔）
     */
    public static String buildIntervalHours(int intervalHours) {
        if (intervalHours <= 0) {
            throw new IllegalArgumentException("小时间隔必须大于 0");
        }
        if (intervalHours < 24) {
            return "0 0 0/" + intervalHours + " * * ?";
        }
        if (intervalHours % 24 == 0) {
            return buildIntervalDays(intervalHours / 24);
        }
        throw new IllegalArgumentException("超过 23 小时且无法整除 24 的间隔无法用单条 Cron 精确表达，请改用 FIXED_RATE 触发模式");
    }

    /**
     * 固定天间隔执行（1~31 天，从每月 1 号起算 1/N）
     */
    public static String buildIntervalDays(int intervalDays) {
        checkRange(intervalDays, 1, 31, "天间隔");
        return intervalDays == 1 ? "0 0 0 * * ?" : "0 0 0 1/" + intervalDays + " * ?";
    }

    private static void checkHms(int hour, int minute, int second) {
        checkRange(hour, 0, 23, "小时");
        checkRange(minute, 0, 59, "分钟");
        checkRange(second, 0, 59, "秒数");
    }

    private static void checkRange(int value, int min, int max, String label) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(label + "取值必须在 " + min + "~" + max + " 之间，当前值=" + value);
        }
    }

    /**
     * 离线使用示例（Cron 构建、合法性校验与未来执行计划预览）
     */
    public static void main(String[] args) {
        String dailyCron = buildEveryDay(2, 30, 0);
        String workdayCron = buildWorkdays(9, 0, 0);
        String intervalCron = buildIntervalMinutes(15);

        System.out.println("每天 02:30:00 => " + dailyCron + " (valid=" + isValid(dailyCron) + ")");
        System.out.println("工作日 09:00  => " + workdayCron + " (valid=" + isValid(workdayCron) + ")");
        System.out.println("每 15 分钟    => " + intervalCron + " (valid=" + isValid(intervalCron) + ")");
        System.out.println("非法表达式诊断 => " + getInvalidMessage("0 * * * * *"));
        System.out.println("未来 3 次触发  => " + getNextExecutionTimes(intervalCron, 3));
    }
}
