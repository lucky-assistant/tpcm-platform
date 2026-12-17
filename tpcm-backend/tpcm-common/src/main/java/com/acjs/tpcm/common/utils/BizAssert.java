package com.acjs.tpcm.common.utils;

import com.acjs.tpcm.common.enums.IResultCode;
import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.common.exception.BizException;

import java.util.Collection;
import java.util.Map;

/**
 * 业务前置条件快速失败（Fail-Fast）断言工具类
 * <p>
 * 作用说明：
 * 1. 替代 Service 层大量重复的 {@code if (xxx) { throw new BizException(...); }} 样板判断，让业务主流程保持扁平清晰；
 * 2. 区别于 Spring {@code Assert}（抛 {@link IllegalArgumentException}，会被全局异常处理归为 500 系统异常），
 *    本类统一抛出受控 {@link BizException}，由框架 {@code GlobalExceptionHandler} 统一记录告警日志并原样返回预期业务码与中文提示；
 * 3. 支持类 SLF4J {@code {}} 占位符模板（仅在断言失败时才延迟格式化），兼顾性能与上下文信息完整记录；
 * 4. {@link #notNull} / {@link #notBlank} / {@link #notEmpty} 在校验通过后直接透传原对象，支持单行链式赋值。
 * </p>
 */
public final class BizAssert {

    private BizAssert() {
    }

    // ========================================================================
    // 一、 布尔条件断言
    // ========================================================================

    public static void isTrue(boolean expression, String message) {
        if (!expression) {
            throw buildException(ResultCode.BAD_REQUEST, message);
        }
    }

    public static void isTrue(boolean expression, String template, Object... args) {
        if (!expression) {
            throw buildException(ResultCode.BAD_REQUEST, template, args);
        }
    }

    public static void isTrue(boolean expression, IResultCode resultCode) {
        if (!expression) {
            throw buildException(resultCode, null);
        }
    }

    public static void isTrue(boolean expression, IResultCode resultCode, String customMessage) {
        if (!expression) {
            throw buildException(resultCode, customMessage);
        }
    }

    public static void isTrue(boolean expression, IResultCode resultCode, String template, Object... args) {
        if (!expression) {
            throw buildException(resultCode, template, args);
        }
    }

    public static void isFalse(boolean expression, String message) {
        isTrue(!expression, message);
    }

    public static void isFalse(boolean expression, String template, Object... args) {
        isTrue(!expression, template, args);
    }

    public static void isFalse(boolean expression, IResultCode resultCode) {
        isTrue(!expression, resultCode);
    }

    public static void isFalse(boolean expression, IResultCode resultCode, String customMessage) {
        isTrue(!expression, resultCode, customMessage);
    }

    public static void isFalse(boolean expression, IResultCode resultCode, String template, Object... args) {
        isTrue(!expression, resultCode, template, args);
    }

    // ========================================================================
    // 二、 空值、空白与集合断言（通过后返回原对象，便于一行取值）
    // ========================================================================

    public static <T> T notNull(T object, String message) {
        if (object == null) {
            throw buildException(ResultCode.BAD_REQUEST, message);
        }
        return object;
    }

    public static <T> T notNull(T object, String template, Object... args) {
        if (object == null) {
            throw buildException(ResultCode.BAD_REQUEST, template, args);
        }
        return object;
    }

    public static <T> T notNull(T object, IResultCode resultCode) {
        if (object == null) {
            throw buildException(resultCode, null);
        }
        return object;
    }

    public static <T> T notNull(T object, IResultCode resultCode, String customMessage) {
        if (object == null) {
            throw buildException(resultCode, customMessage);
        }
        return object;
    }

    public static <T> T notNull(T object, IResultCode resultCode, String template, Object... args) {
        if (object == null) {
            throw buildException(resultCode, template, args);
        }
        return object;
    }

    public static void isNull(Object object, String message) {
        if (object != null) {
            throw buildException(ResultCode.BAD_REQUEST, message);
        }
    }

    public static void isNull(Object object, String template, Object... args) {
        if (object != null) {
            throw buildException(ResultCode.BAD_REQUEST, template, args);
        }
    }

    public static void isNull(Object object, IResultCode resultCode) {
        if (object != null) {
            throw buildException(resultCode, null);
        }
    }

    public static void isNull(Object object, IResultCode resultCode, String customMessage) {
        if (object != null) {
            throw buildException(resultCode, customMessage);
        }
    }

    public static void isNull(Object object, IResultCode resultCode, String template, Object... args) {
        if (object != null) {
            throw buildException(resultCode, template, args);
        }
    }

    public static String notBlank(String text, String message) {
        if (StringUtils.isBlank(text)) {
            throw buildException(ResultCode.BAD_REQUEST, message);
        }
        return text;
    }

    public static String notBlank(String text, String template, Object... args) {
        if (StringUtils.isBlank(text)) {
            throw buildException(ResultCode.BAD_REQUEST, template, args);
        }
        return text;
    }

    public static String notBlank(String text, IResultCode resultCode) {
        if (StringUtils.isBlank(text)) {
            throw buildException(resultCode, null);
        }
        return text;
    }

    public static String notBlank(String text, IResultCode resultCode, String customMessage) {
        if (StringUtils.isBlank(text)) {
            throw buildException(resultCode, customMessage);
        }
        return text;
    }

    public static String notBlank(String text, IResultCode resultCode, String template, Object... args) {
        if (StringUtils.isBlank(text)) {
            throw buildException(resultCode, template, args);
        }
        return text;
    }

    public static <T extends Collection<?>> T notEmpty(T collection, String message) {
        if (CollectionUtils.isEmpty(collection)) {
            throw buildException(ResultCode.BAD_REQUEST, message);
        }
        return collection;
    }

    public static <T extends Collection<?>> T notEmpty(T collection, String template, Object... args) {
        if (CollectionUtils.isEmpty(collection)) {
            throw buildException(ResultCode.BAD_REQUEST, template, args);
        }
        return collection;
    }

    public static <T extends Collection<?>> T notEmpty(T collection, IResultCode resultCode) {
        if (CollectionUtils.isEmpty(collection)) {
            throw buildException(resultCode, null);
        }
        return collection;
    }

    public static <T extends Collection<?>> T notEmpty(T collection, IResultCode resultCode, String customMessage) {
        if (CollectionUtils.isEmpty(collection)) {
            throw buildException(resultCode, customMessage);
        }
        return collection;
    }

    public static <T extends Collection<?>> T notEmpty(
            T collection, IResultCode resultCode, String template, Object... args) {
        if (CollectionUtils.isEmpty(collection)) {
            throw buildException(resultCode, template, args);
        }
        return collection;
    }

    public static <T extends Map<?, ?>> T notEmpty(T map, String message) {
        if (CollectionUtils.isEmpty(map)) {
            throw buildException(ResultCode.BAD_REQUEST, message);
        }
        return map;
    }

    public static <T extends Map<?, ?>> T notEmpty(T map, String template, Object... args) {
        if (CollectionUtils.isEmpty(map)) {
            throw buildException(ResultCode.BAD_REQUEST, template, args);
        }
        return map;
    }

    public static <T extends Map<?, ?>> T notEmpty(T map, IResultCode resultCode) {
        if (CollectionUtils.isEmpty(map)) {
            throw buildException(resultCode, null);
        }
        return map;
    }

    public static <T extends Map<?, ?>> T notEmpty(T map, IResultCode resultCode, String customMessage) {
        if (CollectionUtils.isEmpty(map)) {
            throw buildException(resultCode, customMessage);
        }
        return map;
    }

    public static <T extends Map<?, ?>> T notEmpty(T map, IResultCode resultCode, String template, Object... args) {
        if (CollectionUtils.isEmpty(map)) {
            throw buildException(resultCode, template, args);
        }
        return map;
    }

    private static BizException buildException(IResultCode resultCode, String message, Object... args) {
        IResultCode effectiveCode = (resultCode != null) ? resultCode : ResultCode.BAD_REQUEST;
        String effectiveMessage;
        if (StringUtils.isBlank(message)) {
            effectiveMessage = effectiveCode.getMessage();
        } else if (args != null && args.length > 0) {
            effectiveMessage = StringUtils.format(message, args);
        } else {
            effectiveMessage = message;
        }
        return new BizException(effectiveCode, effectiveMessage);
    }

    /**
     * 完整用法演示示例（可直接运行）
     */
    public static void main(String[] args) {
        String account = notBlank("admin", "登录账号不能为空");
        isTrue(account.length() >= 3, "账号[{}]长度不能少于{}位", account, 3);
        try {
            isNull("existingUser", ResultCode.CONFLICT_DUPLICATE, "账号[{}]已存在", account);
        } catch (BizException ex) {
            System.out.println("捕获受控业务异常 => code=" + ex.getCode() + ", message=" + ex.getMessage());
        }
    }
}
