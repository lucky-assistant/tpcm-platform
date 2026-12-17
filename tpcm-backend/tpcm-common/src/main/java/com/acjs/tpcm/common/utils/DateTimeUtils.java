package com.acjs.tpcm.common.utils;

import com.acjs.tpcm.common.enums.TimePrecision;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.Period;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.temporal.ChronoField;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 全场景、多精度、跨时区日期时间工具类（基于线程安全的 {@code java.time} 体系）
 * <p>
 * 维度覆盖：
 * 1. 支持 LocalDateTime、LocalDate、LocalTime、OffsetDateTime、ZonedDateTime、Instant、传统 Date 与秒/毫秒时间戳互转；
 * 2. 支持 {@link TimePrecision} 秒、毫秒、微秒、纳秒四级精度格式化输出与时间截断；
 * 3. 完整支持 ISO-8601 标准格式（如 2026-11-29T19:16:53Z、2026-11-29T19:16:53.123+08:00、2026-11-29T19:16:53）；
 * 4. 支持任意时区（ZoneId，如 UTC <-> Asia/Shanghai <-> America/New_York）无损转换，自动处理夏令时；
 * 5. 支持多种常见字符串智能解析、日/周/月/年起止边界计算、区间判断与日期遍历，以及基于 {@link System#nanoTime()} 的单调耗时测量。
 * </p>
 */
public final class DateTimeUtils {

    /**
     * 默认中国标准时区（Asia/Shanghai，东八区）
     */
    public static final ZoneId DEFAULT_ZONE = ZoneId.of("Asia/Shanghai");

    /**
     * 协调世界时零时区（UTC）
     */
    public static final ZoneId UTC_ZONE = ZoneOffset.UTC;

    public static final String PATTERN_STANDARD = "yyyy-MM-dd HH:mm:ss";
    public static final String PATTERN_COMPACT = "yyyyMMddHHmmss";
    public static final String PATTERN_DATE = "yyyy-MM-dd";
    public static final String PATTERN_DATE_COMPACT = "yyyyMMdd";
    public static final String PATTERN_TIME = "HH:mm:ss";
    public static final String PATTERN_SLASH = "yyyy/MM/dd HH:mm:ss";

    /**
     * 格式化器缓存最大容量（防止极端场景动态传入大量自定义 pattern 导致内存无限增长）
     */
    private static final int MAX_FORMATTER_CACHE_SIZE = 256;

    /**
     * 缓存自定义格式化器，避免重复创建开销
     */
    private static final Map<String, DateTimeFormatter> FORMATTER_CACHE = new ConcurrentHashMap<>();

    /**
     * 支持可变小数位（0~9位纳秒）的标准常规日期时间解析器
     */
    private static final DateTimeFormatter FLEXIBLE_STANDARD_PARSER = new DateTimeFormatterBuilder()
            .appendPattern("yyyy-MM-dd HH:mm:ss")
            .optionalStart()
            .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, true)
            .optionalEnd()
            .toFormatter();

    /**
     * 多格式兜底候选列表
     */
    private static final List<DateTimeFormatter> FALLBACK_PARSERS = List.of(
            FLEXIBLE_STANDARD_PARSER,
            DateTimeFormatter.ISO_LOCAL_DATE_TIME,
            DateTimeFormatter.ofPattern(PATTERN_SLASH),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"),
            DateTimeFormatter.ofPattern(PATTERN_COMPACT)
    );

    private DateTimeUtils() {
    }

    public static DateTimeFormatter getFormatter(String pattern) {
        if (pattern == null || pattern.isBlank()) {
            throw new IllegalArgumentException("日期时间格式模板不能为空");
        }
        DateTimeFormatter cached = FORMATTER_CACHE.get(pattern);
        if (cached != null) {
            return cached;
        }
        DateTimeFormatter created = DateTimeFormatter.ofPattern(pattern);
        if (FORMATTER_CACHE.size() < MAX_FORMATTER_CACHE_SIZE) {
            FORMATTER_CACHE.putIfAbsent(pattern, created);
        }
        return created;
    }

    // ========================================================================
    // 一、 当前时间快捷获取
    // ========================================================================

    public static LocalDateTime now() {
        return LocalDateTime.now(DEFAULT_ZONE);
    }

    public static LocalDate today() {
        return LocalDate.now(DEFAULT_ZONE);
    }

    public static String nowStr() {
        return format(now());
    }

    public static String nowStr(String pattern) {
        return format(now(), pattern);
    }

    public static String todayStr() {
        return formatDate(today());
    }

    // ========================================================================
    // 二、 多精度格式化、日期/时间格式化与时间截断
    // ========================================================================

    /**
     * 按默认秒级精度格式化（yyyy-MM-dd HH:mm:ss）
     */
    public static String format(LocalDateTime dateTime) {
        return format(dateTime, TimePrecision.SECOND);
    }

    /**
     * 按指定的四级时间精度（秒 / 毫秒 / 微秒 / 纳秒）格式化 LocalDateTime
     */
    public static String format(LocalDateTime dateTime, TimePrecision precision) {
        if (dateTime == null) {
            return null;
        }
        TimePrecision target = (precision == null) ? TimePrecision.SECOND : precision;
        return dateTime.truncatedTo(target.getChronoUnit())
                .format(getFormatter(target.getStandardPattern()));
    }

    /**
     * 按自定义格式模板格式化 LocalDateTime
     */
    public static String format(LocalDateTime dateTime, String pattern) {
        if (dateTime == null || pattern == null) {
            return null;
        }
        return dateTime.format(getFormatter(pattern));
    }

    /**
     * 格式化 LocalDate（默认 yyyy-MM-dd）
     */
    public static String formatDate(LocalDate date) {
        return formatDate(date, PATTERN_DATE);
    }

    /**
     * 按自定义格式模板格式化 LocalDate
     */
    public static String formatDate(LocalDate date, String pattern) {
        if (date == null || pattern == null) {
            return null;
        }
        return date.format(getFormatter(pattern));
    }

    /**
     * 格式化 LocalTime（默认 HH:mm:ss）
     */
    public static String formatTime(LocalTime time) {
        return formatTime(time, PATTERN_TIME);
    }

    /**
     * 按自定义格式模板格式化 LocalTime
     */
    public static String formatTime(LocalTime time, String pattern) {
        if (time == null || pattern == null) {
            return null;
        }
        return time.format(getFormatter(pattern));
    }

    /**
     * 解析 LocalDate（支持 yyyy-MM-dd 与 yyyyMMdd）
     */
    public static LocalDate parseDate(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String s = text.trim();
        if (s.length() == 8 && s.chars().allMatch(Character::isDigit)) {
            return LocalDate.parse(s, getFormatter(PATTERN_DATE_COMPACT));
        }
        return LocalDate.parse(s, getFormatter(PATTERN_DATE));
    }

    public static LocalDate parseDate(String text, String pattern) {
        if (text == null || text.isBlank() || pattern == null) {
            return null;
        }
        return LocalDate.parse(text.trim(), getFormatter(pattern));
    }

    /**
     * 解析 LocalTime（默认 HH:mm:ss）
     */
    public static LocalTime parseTime(String text) {
        return parseTime(text, PATTERN_TIME);
    }

    public static LocalTime parseTime(String text, String pattern) {
        if (text == null || text.isBlank() || pattern == null) {
            return null;
        }
        return LocalTime.parse(text.trim(), getFormatter(pattern));
    }

    /**
     * 将时间截断到指定精度（例如去除微秒/纳秒尾数保留到毫秒或秒）
     */
    public static LocalDateTime truncate(LocalDateTime dateTime, TimePrecision precision) {
        if (dateTime == null || precision == null) {
            return dateTime;
        }
        return dateTime.truncatedTo(precision.getChronoUnit());
    }

    // ========================================================================
    // 三、 ISO-8601 标准格式与跨时区转换
    // ========================================================================

    /**
     * 将本地时间（按默认东八区解释）转换为 UTC 零时区 ISO-8601 字符串（末尾带 Z，支持指定精度）
     * 例如：2026-11-29T12:30:00.123Z
     */
    public static String toUtcIsoString(LocalDateTime localDateTime, TimePrecision precision) {
        if (localDateTime == null) {
            return null;
        }
        TimePrecision target = (precision == null) ? TimePrecision.MILLIS : precision;
        Instant instant = localDateTime.atZone(DEFAULT_ZONE).toInstant().truncatedTo(target.getChronoUnit());
        return DateTimeFormatter.ISO_INSTANT.format(instant);
    }

    /**
     * 将本地时间按指定时区转换为带偏移量的 ISO-8601 字符串（如 2026-11-29T20:30:00+08:00）
     */
    public static String toOffsetIsoString(LocalDateTime localDateTime, ZoneId zoneId, TimePrecision precision) {
        if (localDateTime == null) {
            return null;
        }
        ZoneId targetZone = (zoneId == null) ? DEFAULT_ZONE : zoneId;
        TimePrecision targetPrecision = (precision == null) ? TimePrecision.SECOND : precision;
        OffsetDateTime odt = localDateTime.truncatedTo(targetPrecision.getChronoUnit())
                .atZone(targetZone)
                .toOffsetDateTime();
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(odt);
    }

    /**
     * 解析任意 ISO-8601 字符串（支持末尾 Z、+08:00 偏移或无偏移格式），并转换到指定目标时区的 LocalDateTime
     */
    public static LocalDateTime parseIsoToZone(String isoText, ZoneId targetZone) {
        if (isoText == null || isoText.isBlank()) {
            return null;
        }
        String trimmed = isoText.trim();
        ZoneId destZone = (targetZone == null) ? DEFAULT_ZONE : targetZone;
        if (trimmed.endsWith("Z") || trimmed.endsWith("z") || hasOffsetSuffix(trimmed)) {
            String normalized = trimmed.endsWith("z")
                    ? trimmed.substring(0, trimmed.length() - 1) + "Z"
                    : trimmed;
            OffsetDateTime odt = OffsetDateTime.parse(normalized, DateTimeFormatter.ISO_OFFSET_DATE_TIME);
            return odt.atZoneSameInstant(destZone).toLocalDateTime();
        }
        return LocalDateTime.parse(trimmed, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
    }

    /**
     * 在任意两个时区之间进行无损时间换算（自动处理夏令时 DST）
     */
    public static LocalDateTime convertTimezone(LocalDateTime sourceTime, ZoneId fromZone, ZoneId toZone) {
        if (sourceTime == null) {
            return null;
        }
        ZonedDateTime sourceZoned = sourceTime.atZone(fromZone == null ? DEFAULT_ZONE : fromZone);
        return sourceZoned.withZoneSameInstant(toZone == null ? DEFAULT_ZONE : toZone).toLocalDateTime();
    }

    // ========================================================================
    // 四、 多格式智能解析与传统类型 / 时间戳互转
    // ========================================================================

    /**
     * 智能解析常见日期时间字符串为 LocalDateTime（支持标准格式、带毫秒/纳秒、斜杠格式、ISO格式、纯日期格式）
     */
    public static LocalDateTime parseSmart(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String s = text.trim();
        if (s.contains("T")) {
            return parseIsoToZone(s, DEFAULT_ZONE);
        }
        if (s.length() == 10 && s.charAt(4) == '-') {
            return LocalDate.parse(s, getFormatter(PATTERN_DATE)).atStartOfDay();
        }
        if (s.length() == 8 && s.chars().allMatch(Character::isDigit)) {
            return LocalDate.parse(s, getFormatter(PATTERN_DATE_COMPACT)).atStartOfDay();
        }
        for (DateTimeFormatter parser : FALLBACK_PARSERS) {
            try {
                return LocalDateTime.parse(s, parser);
            } catch (Exception ignored) {
                // 继续尝试下一个格式
            }
        }
        throw new IllegalArgumentException("无法识别的日期时间字符串格式: " + text);
    }

    public static long toEpochMilli(LocalDateTime dateTime) {
        if (dateTime == null) {
            throw new IllegalArgumentException("日期时间不能为空");
        }
        return dateTime.atZone(DEFAULT_ZONE).toInstant().toEpochMilli();
    }

    public static LocalDateTime fromEpochMilli(long epochMilli) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMilli), DEFAULT_ZONE);
    }

    public static long toEpochSecond(LocalDateTime dateTime) {
        if (dateTime == null) {
            throw new IllegalArgumentException("日期时间不能为空");
        }
        return dateTime.atZone(DEFAULT_ZONE).toEpochSecond();
    }

    public static LocalDateTime fromEpochSecond(long epochSecond) {
        return LocalDateTime.ofInstant(Instant.ofEpochSecond(epochSecond), DEFAULT_ZONE);
    }

    public static Date toLegacyDate(LocalDateTime dateTime) {
        return dateTime == null ? null : Date.from(dateTime.atZone(DEFAULT_ZONE).toInstant());
    }

    public static LocalDateTime fromLegacyDate(Date date) {
        return date == null ? null : LocalDateTime.ofInstant(date.toInstant(), DEFAULT_ZONE);
    }

    // ========================================================================
    // 五、 日/周/月/年起止边界、时间差、区间判断与日期列举
    // ========================================================================

    public static LocalDateTime startOfDay(LocalDate date) {
        requireDate(date);
        return date.atStartOfDay();
    }

    /**
     * 获取指定日期次日零点（{@code date.plusDays(1) 00:00:00}）
     * <p>
     * 业内数据库日期区间查询首选：配合 {@link #startOfDay(LocalDate)} 构造左闭右开区间
     * {@code create_time >= startOfDay(start) AND create_time < startOfNextDay(end)}，
     * 完全屏蔽 MySQL/PostgreSQL/Oracle 等不同时间戳小数位精度的进位串日或漏数风险。
     * </p>
     */
    public static LocalDateTime startOfNextDay(LocalDate date) {
        requireDate(date);
        return date.plusDays(1).atStartOfDay();
    }

    /**
     * 获取指定日期的日终时刻（标准 {@link LocalTime#MAX}，23:59:59.999999999）
     * <p>
     * 注意：用于 SQL 区间查询时推荐改用 {@link #startOfNextDay(LocalDate)} 构造半开区间；
     * 若对接历史 {@code <=} 接口需降精度，可配合 {@link #truncate(LocalDateTime, TimePrecision)} 使用。
     * </p>
     */
    public static LocalDateTime endOfDay(LocalDate date) {
        requireDate(date);
        return date.atTime(LocalTime.MAX);
    }

    public static LocalDateTime startOfWeek(LocalDate date) {
        requireDate(date);
        return date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay();
    }

    public static LocalDateTime endOfWeek(LocalDate date) {
        requireDate(date);
        return date.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY)).atTime(LocalTime.MAX);
    }

    public static LocalDateTime startOfMonth(LocalDate date) {
        requireDate(date);
        return date.with(TemporalAdjusters.firstDayOfMonth()).atStartOfDay();
    }

    public static LocalDateTime endOfMonth(LocalDate date) {
        requireDate(date);
        return date.with(TemporalAdjusters.lastDayOfMonth()).atTime(LocalTime.MAX);
    }

    public static LocalDateTime startOfYear(LocalDate date) {
        requireDate(date);
        return date.with(TemporalAdjusters.firstDayOfYear()).atStartOfDay();
    }

    public static LocalDateTime endOfYear(LocalDate date) {
        requireDate(date);
        return date.with(TemporalAdjusters.lastDayOfYear()).atTime(LocalTime.MAX);
    }

    /**
     * 获取指定日期所属季度（1~4）
     */
    public static int getQuarter(LocalDate date) {
        requireDate(date);
        return (date.getMonthValue() - 1) / 3 + 1;
    }

    /**
     * 获取指定日期所在季度的起始时刻（如 Q2 -> 04-01 00:00:00）
     */
    public static LocalDateTime startOfQuarter(LocalDate date) {
        int firstMonth = (getQuarter(date) - 1) * 3 + 1;
        return LocalDate.of(date.getYear(), firstMonth, 1).atStartOfDay();
    }

    /**
     * 获取指定日期所在季度的结束时刻（如 Q2 -> 06-30 23:59:59.999999999）
     */
    public static LocalDateTime endOfQuarter(LocalDate date) {
        int lastMonth = getQuarter(date) * 3;
        return LocalDate.of(date.getYear(), lastMonth, 1)
                .with(TemporalAdjusters.lastDayOfMonth())
                .atTime(LocalTime.MAX);
    }

    /**
     * 判断两个日期时间是否属于同一自然日
     */
    public static boolean isSameDay(LocalDateTime dt1, LocalDateTime dt2) {
        return dt1 != null && dt2 != null && dt1.toLocalDate().equals(dt2.toLocalDate());
    }

    /**
     * 判断指定日期是否为周末（周六或周日）
     */
    public static boolean isWeekend(LocalDate date) {
        if (date == null) {
            return false;
        }
        DayOfWeek dow = date.getDayOfWeek();
        return dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY;
    }

    /**
     * 返回中文星期名称（星期一 ~ 星期日）
     */
    public static String getChineseDayOfWeek(LocalDate date) {
        if (date == null) {
            return "";
        }
        return switch (date.getDayOfWeek()) {
            case MONDAY -> "星期一";
            case TUESDAY -> "星期二";
            case WEDNESDAY -> "星期三";
            case THURSDAY -> "星期四";
            case FRIDAY -> "星期五";
            case SATURDAY -> "星期六";
            case SUNDAY -> "星期日";
        };
    }

    /**
     * 校验日期字符串是否严格符合指定格式及真实日历日期（拒绝 2026-02-30 等非法日期，空值返回 false）
     */
    public static boolean isValidDate(String dateStr, String pattern) {
        if (dateStr == null || dateStr.isBlank() || pattern == null || pattern.isBlank()) {
            return false;
        }
        try {
            String trimmed = dateStr.trim();
            DateTimeFormatter fmt = getFormatter(pattern);
            LocalDate parsed = LocalDate.parse(trimmed, fmt);
            return parsed.format(fmt).equals(trimmed);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 校验日期时间字符串是否严格符合指定格式及真实日历日期（拒绝 2026-02-30 等非法日期，空值返回 false）
     */
    public static boolean isValidDateTime(String dateTimeStr, String pattern) {
        if (dateTimeStr == null || dateTimeStr.isBlank() || pattern == null || pattern.isBlank()) {
            return false;
        }
        try {
            String trimmed = dateTimeStr.trim();
            DateTimeFormatter fmt = getFormatter(pattern);
            LocalDateTime parsed = LocalDateTime.parse(trimmed, fmt);
            return parsed.format(fmt).equals(trimmed);
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 计算周岁年龄（以当前默认时区日期为基准；未来日期返回 0）
     */
    public static int calculateAge(LocalDate birthDate) {
        return calculateAge(birthDate, today());
    }

    /**
     * 计算相对于指定基准日期的周岁年龄（空值或出生日期晚于基准日返回 0）
     */
    public static int calculateAge(LocalDate birthDate, LocalDate referenceDate) {
        if (birthDate == null || referenceDate == null || birthDate.isAfter(referenceDate)) {
            return 0;
        }
        return Period.between(birthDate, referenceDate).getYears();
    }

    /**
     * 返回两个日期时间中的较早值（任一为 null 时返回非 null 方）
     */
    public static LocalDateTime min(LocalDateTime a, LocalDateTime b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.isBefore(b) ? a : b;
    }

    /**
     * 返回两个日期时间中的较晚值（任一为 null 时返回非 null 方）
     */
    public static LocalDateTime max(LocalDateTime a, LocalDateTime b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.isAfter(b) ? a : b;
    }

    /**
     * 计算两个时间之间的差值（end - start）
     */
    public static Duration between(LocalDateTime start, LocalDateTime end) {
        if (start == null || end == null) {
            throw new IllegalArgumentException("起止时间均不能为空");
        }
        return Duration.between(start, end);
    }

    public static long daysBetween(LocalDate start, LocalDate end) {
        if (start == null || end == null) {
            throw new IllegalArgumentException("起止日期均不能为空");
        }
        return ChronoUnit.DAYS.between(start, end);
    }

    public static long hoursBetween(LocalDateTime start, LocalDateTime end) {
        if (start == null || end == null) {
            throw new IllegalArgumentException("起止时间均不能为空");
        }
        return ChronoUnit.HOURS.between(start, end);
    }

    public static long secondsBetween(LocalDateTime start, LocalDateTime end) {
        if (start == null || end == null) {
            throw new IllegalArgumentException("起止时间均不能为空");
        }
        return ChronoUnit.SECONDS.between(start, end);
    }

    /**
     * 判断目标时间是否落在闭区间 [start, end] 内（start/end 可为 null 表示无界）
     */
    public static boolean isBetween(LocalDateTime target, LocalDateTime start, LocalDateTime end) {
        if (target == null) {
            return false;
        }
        boolean afterOrEqStart = (start == null) || !target.isBefore(start);
        boolean beforeOrEqEnd = (end == null) || !target.isAfter(end);
        return afterOrEqStart && beforeOrEqEnd;
    }

    /**
     * 判断给定截止时间是否已过期（相对于当前默认时区时间）
     */
    public static boolean isExpired(LocalDateTime expireTime) {
        return expireTime != null && expireTime.isBefore(now());
    }

    /**
     * 列举 [startDate, endDate] 闭区间内的所有连续日期（包含起止日）
     */
    public static List<LocalDate> listDatesBetween(LocalDate startDate, LocalDate endDate) {
        if (startDate == null || endDate == null || startDate.isAfter(endDate)) {
            return Collections.emptyList();
        }
        List<LocalDate> result = new ArrayList<>();
        LocalDate cursor = startDate;
        while (!cursor.isAfter(endDate)) {
            result.add(cursor);
            cursor = cursor.plusDays(1);
        }
        return result;
    }

    // ========================================================================
    // 六、 基于 System.nanoTime() 的单调抗回拨耗时测量辅助方法
    // ========================================================================

    /**
     * 开启单调高精度计时器（返回当前 {@link System#nanoTime()}，100% 不受时钟回拨影响）
     */
    public static long startTimer() {
        return System.nanoTime();
    }

    /**
     * 根据起始 {@link System#nanoTime()} 计算已流逝的毫秒数（完全不受系统时钟回拨或 NTP 校时影响）
     *
     * @param startNano 起始 System.nanoTime()
     * @return 流逝毫秒数
     */
    public static long elapsedMillis(long startNano) {
        return (System.nanoTime() - startNano) / 1_000_000L;
    }

    private static void requireDate(LocalDate date) {
        if (date == null) {
            throw new IllegalArgumentException("日期不能为空");
        }
    }

    private static boolean hasOffsetSuffix(String iso) {
        int tIdx = iso.indexOf('T');
        if (tIdx < 0) {
            return false;
        }
        String timePart = iso.substring(tIdx + 1);
        return timePart.contains("+") || timePart.contains("-");
    }

    /**
     * 完整用法演示示例（可直接运行）
     */
    public static void main(String[] args) {
        LocalDateTime sample = LocalDateTime.of(2026, 11, 29, 20, 45, 30, 123_456_789);
        System.out.println("=== 1. 四级时间精度格式化演示 ===");
        System.out.println("秒级  (SECOND): " + format(sample, TimePrecision.SECOND));
        System.out.println("毫秒级(MILLIS): " + format(sample, TimePrecision.MILLIS));
        System.out.println("微秒级(MICROS): " + format(sample, TimePrecision.MICROS));
        System.out.println("纳秒级(NANOS) : " + format(sample, TimePrecision.NANOS));

        System.out.println("\n=== 2. ISO-8601 格式化与解析演示 ===");
        String utcIso = toUtcIsoString(sample, TimePrecision.MILLIS);
        String offsetIso = toOffsetIsoString(sample, DEFAULT_ZONE, TimePrecision.SECOND);
        System.out.println("转 UTC ISO(Z)   : " + utcIso);
        System.out.println("转带偏移 ISO    : " + offsetIso);
        System.out.println("解析 UTC 回东八区: " + format(parseIsoToZone(utcIso, DEFAULT_ZONE), TimePrecision.MILLIS));

        System.out.println("\n=== 3. 跨时区无损转换演示 ===");
        LocalDateTime nyTime = convertTimezone(sample, ZoneId.of("Asia/Shanghai"), ZoneId.of("America/New_York"));
        System.out.println("北京时间 20:45 对应纽约时间: " + format(nyTime));

        System.out.println("\n=== 4. 多格式智能解析与单调耗时演示 ===");
        long startNano = startTimer();
        System.out.println("解析纯日期: " + format(parseSmart("2026-11-29")));
        System.out.println("解析斜杠串: " + format(parseSmart("2026/11/29 08:15:00")));
        System.out.println("本周末截止: " + format(endOfWeek(LocalDate.of(2026, 11, 29))));
        System.out.println("本次演示单调流逝耗时(ms): " + elapsedMillis(startNano));

        System.out.println("\n=== 5. 季度、星期、严格日期校验与周岁演示 ===");
        LocalDate sampleDate = LocalDate.of(2026, 5, 16);
        System.out.println("所属季度  : Q" + getQuarter(sampleDate) + " (" + format(startOfQuarter(sampleDate)) + " ~ " + format(endOfQuarter(sampleDate)) + ")");
        System.out.println("中文星期  : " + getChineseDayOfWeek(sampleDate) + " (是否周末=" + isWeekend(sampleDate) + ")");
        System.out.println("严格日历校验 2026-02-30 => " + isValidDate("2026-02-30", PATTERN_DATE));
        System.out.println("周岁计算  : " + calculateAge(LocalDate.of(2000, 1, 1), sampleDate) + " 岁");
    }
}
