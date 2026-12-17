package com.acjs.tpcm.common.utils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/**
 * 通用高精度数值与金额计算工具类（纯 JDK 实现，零框架耦合）
 * <p>
 * 解决 Java 业务开发中高频踩坑点：
 * 1. {@link BigDecimal} 空安全四则运算（防 NPE、除法强制显式精度与舍入模式、除零清晰报错）；
 * 2. 基于 {@link BigDecimal#compareTo} 的数值比较（避免 {@code equals} 把 {@code 1.0} 与 {@code 1.00} 判为不等）；
 * 3. 金额元 ↔ 分无损换算、千分位与百分比线程安全格式化（每次局部构建 DecimalFormat，绝不共享静态实例）；
 * 4. 字符串安全解析为 int / long / BigDecimal（带默认值兜底）。
 * </p>
 */
public final class NumberUtils {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final int DEFAULT_MONEY_SCALE = 2;

    private NumberUtils() {
    }

    // ========================================================================
    // 一、 BigDecimal 空安全四则运算与舍入
    // ========================================================================

    public static BigDecimal nullToZero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    /**
     * 累加多个 BigDecimal（任一 null 自动按 0 处理）
     */
    public static BigDecimal add(BigDecimal... values) {
        BigDecimal sum = BigDecimal.ZERO;
        if (values != null) {
            for (BigDecimal v : values) {
                if (v != null) {
                    sum = sum.add(v);
                }
            }
        }
        return sum;
    }

    /**
     * 减法（a - b，null 按 0 处理）
     */
    public static BigDecimal subtract(BigDecimal a, BigDecimal b) {
        return nullToZero(a).subtract(nullToZero(b));
    }

    /**
     * 乘法（a * b，任一为 null 返回 0）
     */
    public static BigDecimal multiply(BigDecimal a, BigDecimal b) {
        if (a == null || b == null) {
            return BigDecimal.ZERO;
        }
        return a.multiply(b);
    }

    /**
     * 乘法并按指定小数位四舍五入
     */
    public static BigDecimal multiply(BigDecimal a, BigDecimal b, int scale) {
        return scale(multiply(a, b), scale);
    }

    /**
     * 除法（默认四舍五入 {@link RoundingMode#HALF_UP}）
     */
    public static BigDecimal divide(BigDecimal dividend, BigDecimal divisor, int scale) {
        return divide(dividend, divisor, scale, RoundingMode.HALF_UP);
    }

    /**
     * 安全除法（除数为 null 或 0 时明确抛出 {@link IllegalArgumentException}）
     */
    public static BigDecimal divide(BigDecimal dividend, BigDecimal divisor, int scale, RoundingMode roundingMode) {
        if (divisor == null || divisor.compareTo(BigDecimal.ZERO) == 0) {
            throw new IllegalArgumentException("除数不能为 null 或 0");
        }
        RoundingMode mode = (roundingMode == null) ? RoundingMode.HALF_UP : roundingMode;
        return nullToZero(dividend).divide(divisor, scale, mode);
    }

    /**
     * 按四舍五入保留指定小数位
     */
    public static BigDecimal scale(BigDecimal value, int scale) {
        return nullToZero(value).setScale(scale, RoundingMode.HALF_UP);
    }

    // ========================================================================
    // 二、 精确大小比较（基于 compareTo，忽略尾随 0 精度差异）
    // ========================================================================

    public static boolean eq(BigDecimal a, BigDecimal b) {
        return nullToZero(a).compareTo(nullToZero(b)) == 0;
    }

    public static boolean gt(BigDecimal a, BigDecimal b) {
        return nullToZero(a).compareTo(nullToZero(b)) > 0;
    }

    public static boolean ge(BigDecimal a, BigDecimal b) {
        return nullToZero(a).compareTo(nullToZero(b)) >= 0;
    }

    public static boolean lt(BigDecimal a, BigDecimal b) {
        return nullToZero(a).compareTo(nullToZero(b)) < 0;
    }

    public static boolean le(BigDecimal a, BigDecimal b) {
        return nullToZero(a).compareTo(nullToZero(b)) <= 0;
    }

    public static boolean isPositive(BigDecimal value) {
        return value != null && value.compareTo(BigDecimal.ZERO) > 0;
    }

    public static boolean isZero(BigDecimal value) {
        return value == null || value.compareTo(BigDecimal.ZERO) == 0;
    }

    // ========================================================================
    // 三、 金额元 <-> 分换算与线程安全格式化
    // ========================================================================

    /**
     * 金额“元”转“分”（四舍五入取整，如 {@code 12.34} -> {@code 1234L}）
     */
    public static long yuanToFen(BigDecimal yuan) {
        if (yuan == null) {
            return 0L;
        }
        return yuan.multiply(HUNDRED).setScale(0, RoundingMode.HALF_UP).longValueExact();
    }

    /**
     * 金额“分”转“元”（保留 2 位小数，如 {@code 1234L} -> {@code 12.34}）
     */
    public static BigDecimal fenToYuan(long fen) {
        return BigDecimal.valueOf(fen).divide(HUNDRED, DEFAULT_MONEY_SCALE, RoundingMode.HALF_UP);
    }

    /**
     * 线程安全的千分位金额格式化（如 {@code 1234567.89} -> {@code "1,234,567.89"}）
     */
    public static String formatThousands(BigDecimal value, int scale) {
        int safeScale = Math.max(0, scale);
        String pattern = safeScale == 0 ? "#,##0" : "#,##0." + "0".repeat(safeScale);
        DecimalFormat df = new DecimalFormat(pattern, DecimalFormatSymbols.getInstance(Locale.ROOT));
        df.setRoundingMode(RoundingMode.HALF_UP);
        return df.format(nullToZero(value));
    }

    /**
     * 将比率转为百分比字符串（如 {@code 0.8567, 2} -> {@code "85.67%"}）
     */
    public static String formatPercent(BigDecimal ratio, int scale) {
        BigDecimal pct = nullToZero(ratio).multiply(HUNDRED).setScale(Math.max(0, scale), RoundingMode.HALF_UP);
        return pct.toPlainString() + "%";
    }

    // ========================================================================
    // 四、 字符串安全数值解析（带默认值）
    // ========================================================================

    public static int toInt(String text, int defaultValue) {
        if (StringUtils.isBlank(text)) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public static long toLong(String text, long defaultValue) {
        if (StringUtils.isBlank(text)) {
            return defaultValue;
        }
        try {
            return Long.parseLong(text.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    public static BigDecimal toBigDecimal(String text, BigDecimal defaultValue) {
        if (StringUtils.isBlank(text)) {
            return defaultValue;
        }
        try {
            return new BigDecimal(text.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    /**
     * 完整用法演示示例（可直接运行）
     */
    public static void main(String[] args) {
        System.out.println("=== 1. 高精度金额运算 ===");
        BigDecimal price = new BigDecimal("199.90");
        BigDecimal qty = new BigDecimal("3");
        BigDecimal total = multiply(price, qty, 2);
        System.out.println("总金额(元)  : " + total + " -> 千分位: " + formatThousands(total, 2));
        System.out.println("转换为分    : " + yuanToFen(total) + " 分");
        System.out.println("分转回元    : " + fenToYuan(59970L) + " 元");

        System.out.println("\n=== 2. 精确比较与百分比 ===");
        System.out.println("1.0 == 1.00 : " + eq(new BigDecimal("1.0"), new BigDecimal("1.00")));
        System.out.println("占比格式化  : " + formatPercent(divide(new BigDecimal("3"), new BigDecimal("7"), 6), 2));
    }
}
