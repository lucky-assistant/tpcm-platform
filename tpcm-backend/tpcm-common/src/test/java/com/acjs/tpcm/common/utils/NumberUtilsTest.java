package com.acjs.tpcm.common.utils;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link NumberUtils} 单元测试
 */
class NumberUtilsTest {

    @Test
    void shouldPerformNullSafeBigDecimalArithmeticAndComparisons() {
        assertEquals(new BigDecimal("10.50"),
                NumberUtils.add(new BigDecimal("3.20"), null, new BigDecimal("7.30")));
        assertEquals(new BigDecimal("2.5"), NumberUtils.subtract(new BigDecimal("5.0"), new BigDecimal("2.5")));
        assertEquals(new BigDecimal("6.00"), NumberUtils.multiply(new BigDecimal("2.0"), new BigDecimal("3"), 2));
        assertEquals(new BigDecimal("3.33"), NumberUtils.divide(new BigDecimal("10"), new BigDecimal("3"), 2));
        assertThrows(IllegalArgumentException.class,
                () -> NumberUtils.divide(BigDecimal.TEN, BigDecimal.ZERO, 2));

        assertTrue(NumberUtils.eq(new BigDecimal("1.0"), new BigDecimal("1.00")));
        assertTrue(NumberUtils.gt(new BigDecimal("2"), new BigDecimal("1")));
        assertTrue(NumberUtils.le(new BigDecimal("1"), new BigDecimal("1.00")));
        assertTrue(NumberUtils.isPositive(new BigDecimal("0.01")));
        assertTrue(NumberUtils.isZero(null));
    }

    @Test
    void shouldConvertMoneyFormatAndParseSafely() {
        assertEquals(1234L, NumberUtils.yuanToFen(new BigDecimal("12.34")));
        assertEquals(new BigDecimal("12.34"), NumberUtils.fenToYuan(1234L));
        assertEquals("1,234,567.89", NumberUtils.formatThousands(new BigDecimal("1234567.894"), 2));
        assertEquals("85.67%", NumberUtils.formatPercent(new BigDecimal("0.8567"), 2));

        assertEquals(42, NumberUtils.toInt("42", 0));
        assertEquals(-1, NumberUtils.toInt("bad", -1));
        assertEquals(100L, NumberUtils.toLong("100", 0L));
        assertEquals(BigDecimal.TEN, NumberUtils.toBigDecimal("invalid", BigDecimal.TEN));
    }
}
