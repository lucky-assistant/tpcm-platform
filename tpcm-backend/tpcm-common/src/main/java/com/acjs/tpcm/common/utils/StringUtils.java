package com.acjs.tpcm.common.utils;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.StringJoiner;

/**
 * 通用字符串处理工具类（纯 JDK 实现，零框架耦合）
 * <p>
 * 覆盖高频开发场景：空安全判断、默认值兜底、驼峰/下划线命名转换、安全截断与子串、
 * 左右填充、前缀/后缀剥离、分割去空、集合拼接及类 SLF4J {@code {}} 占位符格式化。
 * </p>
 */
public final class StringUtils {

    private StringUtils() {
    }

    // ========================================================================
    // 一、 空安全判断与默认值
    // ========================================================================

    public static boolean isEmpty(CharSequence cs) {
        return cs == null || cs.isEmpty();
    }

    public static boolean isNotEmpty(CharSequence cs) {
        return !isEmpty(cs);
    }

    public static boolean isBlank(CharSequence cs) {
        if (cs == null || cs.isEmpty()) {
            return true;
        }
        for (int i = 0; i < cs.length(); i++) {
            if (!Character.isWhitespace(cs.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    public static boolean isNotBlank(CharSequence cs) {
        return !isBlank(cs);
    }

    /**
     * 若原串为空白则返回默认值
     */
    public static String defaultIfBlank(String str, String defaultValue) {
        return isBlank(str) ? defaultValue : str;
    }

    /**
     * 若原串为 null 或空串则返回默认值
     */
    public static String defaultIfEmpty(String str, String defaultValue) {
        return isEmpty(str) ? defaultValue : str;
    }

    /**
     * 去除首尾空白；若结果为空串则返回 null
     */
    public static String trimToNull(String str) {
        if (str == null) {
            return null;
        }
        String trimmed = str.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    /**
     * 去除首尾空白；入参为 null 时返回空串 ""
     */
    public static String trimToEmpty(String str) {
        return str == null ? "" : str.trim();
    }

    public static boolean equals(CharSequence a, CharSequence b) {
        return Objects.equals(a, b);
    }

    public static boolean equalsIgnoreCase(String a, String b) {
        if (a == null && b == null) {
            return true;
        }
        if (a == null || b == null) {
            return false;
        }
        return a.equalsIgnoreCase(b);
    }

    // ========================================================================
    // 二、 命名风格转换（驼峰 <-> 下划线、首字母大小写）
    // ========================================================================

    /**
     * 小驼峰或大驼峰转全小写下划线（如 {@code userAccountName} -> {@code user_account_name}）
     */
    public static String camelToSnake(String camel) {
        if (isBlank(camel)) {
            return camel;
        }
        StringBuilder sb = new StringBuilder(camel.length() + 4);
        for (int i = 0; i < camel.length(); i++) {
            char c = camel.charAt(i);
            if (Character.isUpperCase(c)) {
                if (i > 0 && camel.charAt(i - 1) != '_') {
                    sb.append('_');
                }
                sb.append(Character.toLowerCase(c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * 下划线转小驼峰（如 {@code user_account_name} -> {@code userAccountName}）
     */
    public static String snakeToCamel(String snake) {
        if (isBlank(snake)) {
            return snake;
        }
        String lower = snake.toLowerCase(Locale.ROOT);
        StringBuilder sb = new StringBuilder(lower.length());
        boolean upperNext = false;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (c == '_') {
                upperNext = sb.length() > 0;
            } else if (upperNext) {
                sb.append(Character.toUpperCase(c));
                upperNext = false;
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /**
     * 首字母大写
     */
    public static String capitalize(String str) {
        if (isEmpty(str)) {
            return str;
        }
        return Character.toUpperCase(str.charAt(0)) + str.substring(1);
    }

    /**
     * 首字母小写
     */
    public static String uncapitalize(String str) {
        if (isEmpty(str)) {
            return str;
        }
        return Character.toLowerCase(str.charAt(0)) + str.substring(1);
    }

    // ========================================================================
    // 三、 截断、安全子串、填充与前后缀剥离
    // ========================================================================

    /**
     * 超长文本截断并追加省略后缀（如 {@code truncate("abcdefgh", 5, "...")} -> {@code "abcde..."}）
     *
     * @param str      原字符串
     * @param maxLen   保留的正文最大长度（不含 ellipsis）
     * @param ellipsis 截断后追加后缀（传 null 视为空串）
     */
    public static String truncate(String str, int maxLen, String ellipsis) {
        if (str == null || maxLen < 0 || str.length() <= maxLen) {
            return str;
        }
        String suffix = (ellipsis == null) ? "" : ellipsis;
        return str.substring(0, maxLen) + suffix;
    }

    /**
     * 越界安全的子串截取（自动将起止索引裁剪至合法范围 [0, len]，不抛 IndexOutOfBoundsException）
     */
    public static String safeSubstring(String str, int startInclusive, int endExclusive) {
        if (str == null) {
            return null;
        }
        int len = str.length();
        int start = Math.max(0, Math.min(startInclusive, len));
        int end = Math.max(start, Math.min(endExclusive, len));
        return str.substring(start, end);
    }

    /**
     * 左侧补齐至指定长度（例如生成定长编号 {@code leftPad("42", 6, '0')} -> {@code "000042"}）
     */
    public static String leftPad(String str, int targetLength, char padChar) {
        if (str == null) {
            return null;
        }
        int padCount = targetLength - str.length();
        if (padCount <= 0) {
            return str;
        }
        return String.valueOf(padChar).repeat(padCount) + str;
    }

    /**
     * 右侧补齐至指定长度
     */
    public static String rightPad(String str, int targetLength, char padChar) {
        if (str == null) {
            return null;
        }
        int padCount = targetLength - str.length();
        if (padCount <= 0) {
            return str;
        }
        return str + String.valueOf(padChar).repeat(padCount);
    }

    /**
     * 若字符串以指定前缀开头则剥离一次，否则原样返回
     */
    public static String removePrefix(String str, String prefix) {
        if (isEmpty(str) || isEmpty(prefix) || !str.startsWith(prefix)) {
            return str;
        }
        return str.substring(prefix.length());
    }

    /**
     * 若字符串以指定后缀结尾则剥离一次，否则原样返回
     */
    public static String removeSuffix(String str, String suffix) {
        if (isEmpty(str) || isEmpty(suffix) || !str.endsWith(suffix)) {
            return str;
        }
        return str.substring(0, str.length() - suffix.length());
    }

    // ========================================================================
    // 四、 分割去空、拼接与 {} 占位符格式化
    // ========================================================================

    /**
     * 按字面分隔符拆分字符串，自动去除每段首尾空白并过滤空白项
     *
     * @param str       原字符串（如 {@code " a , b , , c "}）
     * @param delimiter 字面分隔符（非正则，如 {@code ","} 或 {@code "."}）
     * @return 清洗后的非空元素列表
     */
    public static List<String> splitTrim(String str, String delimiter) {
        if (isBlank(str)) {
            return Collections.emptyList();
        }
        if (isEmpty(delimiter)) {
            return List.of(str.trim());
        }
        List<String> result = new ArrayList<>();
        int start = 0;
        int idx;
        while ((idx = str.indexOf(delimiter, start)) >= 0) {
            String segment = str.substring(start, idx).trim();
            if (!segment.isEmpty()) {
                result.add(segment);
            }
            start = idx + delimiter.length();
        }
        String tail = str.substring(start).trim();
        if (!tail.isEmpty()) {
            result.add(tail);
        }
        return result;
    }

    /**
     * 将集合元素按分隔符拼接为字符串（自动跳过 null 元素）
     */
    public static String join(Iterable<?> elements, String delimiter) {
        if (elements == null) {
            return "";
        }
        StringJoiner joiner = new StringJoiner(delimiter == null ? "" : delimiter);
        for (Object item : elements) {
            if (item != null) {
                joiner.add(String.valueOf(item));
            }
        }
        return joiner.toString();
    }

    /**
     * 类 SLF4J 风格的 {@code {}} 占位符快捷格式化（例如 {@code format("用户[{}]登录失败{}次", "admin", 3)}）
     */
    public static String format(String template, Object... args) {
        if (template == null || args == null || args.length == 0) {
            return template;
        }
        StringBuilder sb = new StringBuilder(template.length() + 32);
        int argIdx = 0;
        int cursor = 0;
        while (argIdx < args.length) {
            int placeholderIdx = template.indexOf("{}", cursor);
            if (placeholderIdx < 0) {
                break;
            }
            sb.append(template, cursor, placeholderIdx);
            sb.append(args[argIdx++]);
            cursor = placeholderIdx + 2;
        }
        sb.append(template, cursor, template.length());
        return sb.toString();
    }

    /**
     * 完整用法演示示例（可直接运行）
     */
    public static void main(String[] args) {
        System.out.println("=== 1. 命名风格互转 ===");
        System.out.println("camelToSnake : " + camelToSnake("userAccountName"));
        System.out.println("snakeToCamel : " + snakeToCamel("user_account_name"));

        System.out.println("\n=== 2. 截断、补齐与拆分拼接 ===");
        System.out.println("truncate     : " + truncate("可信管理平台", 8, "..."));
        System.out.println("leftPad      : " + leftPad("78", 6, '0'));
        List<String> tags = splitTrim(" java , spring-boot , , redis ", ",");
        System.out.println("splitTrim    : " + tags);
        System.out.println("join         : " + join(tags, " | "));

        System.out.println("\n=== 3. 占位符格式化 ===");
        System.out.println(format("账号 [{}] 在 {} 登录成功，耗时 {} ms", "admin", "127.0.0.1", 12));
    }
}
