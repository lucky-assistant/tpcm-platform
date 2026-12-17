package com.acjs.tpcm.common.utils;

import com.acjs.tpcm.common.enums.IResultCode;
import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.common.exception.BizException;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link BizAssert} 单元测试（覆盖全量对称重载、{} 占位符懒格式化与空错误码安全兜底）
 */
class BizAssertTest {

    @Test
    void shouldPassAndReturnNonNullValues() {
        BizAssert.isTrue(true, "不应抛错");
        BizAssert.isTrue(true, "商品[{}]库存不足", "SKU_01");
        BizAssert.isFalse(false, "不应抛错");
        BizAssert.isNull(null, ResultCode.CONFLICT_DUPLICATE, "账号[{}]已存在", "admin");

        assertEquals("ok", BizAssert.notNull("ok", "不能为空"));
        assertEquals("admin", BizAssert.notBlank("admin", ResultCode.BAD_REQUEST, "账号不能为空"));
        assertEquals(List.of(1), BizAssert.notEmpty(List.of(1), ResultCode.BAD_REQUEST, "列表不能为空"));
        assertEquals(Map.of("k", "v"), BizAssert.notEmpty(Map.of("k", "v"), ResultCode.BAD_REQUEST, "Map 不能为空"));
    }

    @Test
    void shouldThrowBizExceptionWithExpectedCodeTemplateAndSafeFallback() {
        BizException e1 = assertThrows(BizException.class,
                () -> BizAssert.isTrue(false, "商品[{}]库存不足，剩余{}", "SKU_01", 2));
        assertEquals(ResultCode.BAD_REQUEST.getCode(), e1.getCode());
        assertEquals("商品[SKU_01]库存不足，剩余2", e1.getMessage());

        BizException e2 = assertThrows(BizException.class,
                () -> BizAssert.notNull(null, ResultCode.NOT_FOUND, "订单[{}]不存在", 9001L));
        assertEquals(ResultCode.NOT_FOUND.getCode(), e2.getCode());
        assertEquals("订单[9001]不存在", e2.getMessage());

        BizException e3 = assertThrows(BizException.class,
                () -> BizAssert.isNull("dup", ResultCode.CONFLICT_DUPLICATE, "账号[{}]已存在", "zhangsan"));
        assertEquals(ResultCode.CONFLICT_DUPLICATE.getCode(), e3.getCode());
        assertEquals("账号[zhangsan]已存在", e3.getMessage());

        BizException e4 = assertThrows(BizException.class,
                () -> BizAssert.notBlank("   ", ResultCode.BAD_REQUEST, "字段[{}]不能为空", "userName"));
        assertEquals("字段[userName]不能为空", e4.getMessage());

        BizException e5 = assertThrows(BizException.class,
                () -> BizAssert.notEmpty(Collections.emptyList(), ResultCode.BAD_REQUEST, "至少选择{}项", 1));
        assertEquals("至少选择1项", e5.getMessage());

        BizException e6 = assertThrows(BizException.class,
                () -> BizAssert.notEmpty(Collections.emptyMap(), ResultCode.BAD_REQUEST, "配置[{}]为空", "sync"));
        assertEquals("配置[sync]为空", e6.getMessage());

        // 误传 null 错误码或空白文案时安全兜底，绝不抛 NPE
        BizException fallbackCode = assertThrows(BizException.class,
                () -> BizAssert.isFalse(true, (IResultCode) null));
        assertEquals(ResultCode.BAD_REQUEST.getCode(), fallbackCode.getCode());
        assertEquals(ResultCode.BAD_REQUEST.getMessage(), fallbackCode.getMessage());

        BizException fallbackMsg = assertThrows(BizException.class,
                () -> BizAssert.notNull(null, ResultCode.FORBIDDEN, "   "));
        assertEquals(ResultCode.FORBIDDEN.getCode(), fallbackMsg.getCode());
        assertEquals(ResultCode.FORBIDDEN.getMessage(), fallbackMsg.getMessage());

        // 占位符边界：不传参时字面量 {} 原样保留；传 String null 变量能正常格式化为 null；参数含 {} 不二次替换
        BizException literalBrace = assertThrows(BizException.class,
                () -> BizAssert.isTrue(false, "请求体不能是空JSON {}"));
        assertEquals("请求体不能是空JSON {}", literalBrace.getMessage());

        String nullAccount = null;
        BizException nullVar = assertThrows(BizException.class,
                () -> BizAssert.isTrue(false, "账号[{}]非法", nullAccount));
        assertEquals("账号[null]非法", nullVar.getMessage());

        BizException braceArg = assertThrows(BizException.class,
                () -> BizAssert.isTrue(false, "字段[{}]值[{}]", "{}", "ok"));
        assertEquals("字段[{}]值[ok]", braceArg.getMessage());
    }
}
