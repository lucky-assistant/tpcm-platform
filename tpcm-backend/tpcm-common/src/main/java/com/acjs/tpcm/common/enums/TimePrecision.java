package com.acjs.tpcm.common.enums;

import java.time.temporal.ChronoUnit;

/**
 * 日期时间精度等级枚举
 * <p>
 * 支持按秒（SECOND）、毫秒（MILLIS）、微秒（MICROS）、纳秒（NANOS）四级精度控制日期时间格式化输出与时间截断。
 * </p>
 */
public enum TimePrecision {

    /**
     * 秒级精度（yyyy-MM-dd HH:mm:ss）
     */
    SECOND("yyyy-MM-dd HH:mm:ss", ChronoUnit.SECONDS),

    /**
     * 毫秒级精度（yyyy-MM-dd HH:mm:ss.SSS）
     */
    MILLIS("yyyy-MM-dd HH:mm:ss.SSS", ChronoUnit.MILLIS),

    /**
     * 微秒级精度（yyyy-MM-dd HH:mm:ss.SSSSSS）
     */
    MICROS("yyyy-MM-dd HH:mm:ss.SSSSSS", ChronoUnit.MICROS),

    /**
     * 纳秒级精度（yyyy-MM-dd HH:mm:ss.SSSSSSSSS）
     */
    NANOS("yyyy-MM-dd HH:mm:ss.SSSSSSSSS", ChronoUnit.NANOS);

    private final String standardPattern;
    private final ChronoUnit chronoUnit;

    TimePrecision(String standardPattern, ChronoUnit chronoUnit) {
        this.standardPattern = standardPattern;
        this.chronoUnit = chronoUnit;
    }

    public String getStandardPattern() {
        return standardPattern;
    }

    public ChronoUnit getChronoUnit() {
        return chronoUnit;
    }
}
