package com.acjs.tpcm.common.utils;

import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.Locale;
import java.util.UUID;

/**
 * 统一 ID 与安全随机码生成工具类
 * <p>
 * 聚合日常高频 ID 生成场景：
 * 1. 分布式 64 位抗回拨雪花 ID（{@link #nextSnowflakeId()} / {@link #nextSnowflakeIdStr()}）；
 * 2. 标准 UUID 与无横杠 32 位 UUID（{@link #uuid()} / {@link #simpleUuid()}）；
 * 3. 基于密码学级 {@link SecureRandom} 的安全随机字母数字串、纯数字验证码与 URL 友好短码；
 * 4. 带业务前缀的日期流水号（如 {@code ORD20261130101530849201}）。
 * </p>
 */
public final class IdUtils {

    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final char[] ALPHANUMERIC_CHARS =
            "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz".toCharArray();
    private static final char[] URL_SAFE_CHARS =
            "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz_-".toCharArray();
    private static final char[] DIGIT_CHARS = "0123456789".toCharArray();

    private IdUtils() {
    }

    /**
     * 生成 64 位趋势递增雪花 ID（long）
     */
    public static long nextSnowflakeId() {
        return MonotonicSnowflake.generateId();
    }

    /**
     * 生成 64 位趋势递增雪花 ID（字符串形式，前端直接透传防精度丢失）
     */
    public static String nextSnowflakeIdStr() {
        return String.valueOf(MonotonicSnowflake.generateId());
    }

    /**
     * 从雪花 ID 中反解出生成时的本地时间
     */
    public static LocalDateTime parseSnowflakeTime(long snowflakeId) {
        long epochMillis = MonotonicSnowflake.extractTimestampMillis(snowflakeId);
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(epochMillis), DateTimeUtils.DEFAULT_ZONE);
    }

    /**
     * 生成标准 36 位带连字符 UUID
     */
    public static String uuid() {
        return UUID.randomUUID().toString();
    }

    /**
     * 生成 32 位无连字符精简 UUID（常用于文件名、Token、TraceId）
     */
    public static String simpleUuid() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * 生成指定长度的密码学安全随机字母数字串（适用于 AppKey / AppSecret / 随机口令）
     */
    public static String randomAlphanumeric(int length) {
        return randomFromAlphabet(ALPHANUMERIC_CHARS, length);
    }

    /**
     * 生成指定长度的 URL 安全随机短码（类似 NanoID）
     */
    public static String randomShortId(int length) {
        return randomFromAlphabet(URL_SAFE_CHARS, length);
    }

    /**
     * 生成指定长度的安全随机数字串（适用于短信/邮箱验证码）
     */
    public static String randomDigits(int length) {
        return randomFromAlphabet(DIGIT_CHARS, length);
    }

    /**
     * 生成带业务前缀的可读业务单号（格式：{PREFIX}{yyyyMMddHHmmss}{6位安全随机数}）
     */
    public static String bizNo(String prefix) {
        String safePrefix = (prefix == null) ? "" : prefix.trim().toUpperCase(Locale.ROOT);
        return safePrefix + DateTimeUtils.nowStr(DateTimeUtils.PATTERN_COMPACT) + randomDigits(6);
    }

    private static String randomFromAlphabet(char[] alphabet, int length) {
        if (length <= 0) {
            return "";
        }
        char[] out = new char[length];
        for (int i = 0; i < length; i++) {
            out[i] = alphabet[SECURE_RANDOM.nextInt(alphabet.length)];
        }
        return new String(out);
    }

    /**
     * 完整用法演示示例（可直接运行）
     */
    public static void main(String[] args) {
        long sfId = nextSnowflakeId();
        System.out.println("雪花 ID        : " + sfId + " (反解时间: " + DateTimeUtils.format(parseSnowflakeTime(sfId)) + ")");
        System.out.println("标准 UUID      : " + uuid());
        System.out.println("精简 32位 UUID : " + simpleUuid());
        System.out.println("随机字母数字   : " + randomAlphanumeric(16));
        System.out.println("URL安全短码    : " + randomShortId(12));
        System.out.println("6位数字验证码  : " + randomDigits(6));
        System.out.println("业务单号       : " + bizNo("ORD"));
    }
}
