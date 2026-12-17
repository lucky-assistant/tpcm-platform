package com.acjs.tpcm.common.utils;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 常用正则表达式常量、预编译校验与真实算法核验工具类
 * <p>
 * 1. 字符串常量可直接用于 Jakarta Validation 的 {@code @Pattern(regexp = RegexUtils.MOBILE)} 注解；
 * 2. 预编译 {@link Pattern} 实例避免业务代码高频调用 {@code String.matches()} 造成的重复编译开销；
 * 3. 提供 18 位身份证真实校验（出生日期 + GB 11643 第 18 位加权校验码）与银行卡 Luhn 算法校验。
 * </p>
 */
public final class RegexUtils {

    /** 中国大陆 11 位手机号 */
    public static final String MOBILE = "^1[3-9]\\d{9}$";

    /** 通用电子邮箱 */
    public static final String EMAIL = "^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$";

    /** 中国大陆 18 位居民身份证号（基础格式） */
    public static final String ID_CARD_18 = "^[1-9]\\d{5}(19|20)\\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])\\d{3}[0-9Xx]$";

    /** 统一社会信用代码（18 位） */
    public static final String UNIFIED_SOCIAL_CREDIT_CODE = "^[0-9A-HJ-NPQRTUWXY]{2}\\d{6}[0-9A-HJ-NPQRTUWXY]{10}$";

    /** 登录账号（字母开头，允许字母、数字、下划线、短横线、点号，3~32 位） */
    public static final String USERNAME = "^[a-zA-Z][a-zA-Z0-9_.-]{2,31}$";

    /** 强口令基础格式（8~32 位可见 ASCII 字符，须同时包含大写字母、小写字母、数字和特殊符号，不含空白及非 ASCII 字符） */
    public static final String STRONG_PASSWORD = "^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^a-zA-Z0-9])[\\x21-\\x7E]{8,32}$";

    /** 强口令策略统一提示文案（与前端 STRONG_PASSWORD_TIP 保持完全一致） */
    public static final String STRONG_PASSWORD_TIP =
            "8~32位可见ASCII字符，须同时包含大写字母、小写字母、数字与特殊符号，且不得包含登录账号（如 Trust@14723）";

    /** 标准 IPv4 地址 */
    public static final String IPV4 = "^((25[0-5]|2[0-4]\\d|1\\d{2}|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d{2}|[1-9]?\\d)$";

    /** HTTP / HTTPS URL */
    public static final String HTTP_URL = "^https?://[\\w.-]+(:\\d+)?(/\\S*)?$";

    /** 纯中文字符 */
    public static final String CHINESE_ONLY = "^[\\u4e00-\\u9fa5]+$";

    /** 纯数字 */
    public static final String DIGITS_ONLY = "^\\d+$";

    public static final Pattern MOBILE_PATTERN = Pattern.compile(MOBILE);
    public static final Pattern EMAIL_PATTERN = Pattern.compile(EMAIL);
    public static final Pattern ID_CARD_18_PATTERN = Pattern.compile(ID_CARD_18);
    public static final Pattern USCC_PATTERN = Pattern.compile(UNIFIED_SOCIAL_CREDIT_CODE);
    public static final Pattern USERNAME_PATTERN = Pattern.compile(USERNAME);
    public static final Pattern STRONG_PASSWORD_PATTERN = Pattern.compile(STRONG_PASSWORD);
    public static final Pattern IPV4_PATTERN = Pattern.compile(IPV4);
    public static final Pattern HTTP_URL_PATTERN = Pattern.compile(HTTP_URL);
    public static final Pattern CHINESE_ONLY_PATTERN = Pattern.compile(CHINESE_ONLY);
    public static final Pattern DIGITS_ONLY_PATTERN = Pattern.compile(DIGITS_ONLY);

    private static final int[] ID_CARD_WEIGHTS = {7, 9, 10, 5, 8, 4, 2, 1, 6, 3, 7, 9, 10, 5, 8, 4, 2};
    private static final char[] ID_CARD_CHECK_CODES = {'1', '0', 'X', '9', '8', '7', '6', '5', '4', '3', '2'};
    private static final DateTimeFormatter STRICT_BIRTH_FMT =
            DateTimeFormatter.ofPattern("uuuuMMdd").withResolverStyle(ResolverStyle.STRICT);

    private RegexUtils() {
    }

    public static boolean matches(Pattern pattern, String input) {
        return pattern != null && input != null && pattern.matcher(input).matches();
    }

    public static boolean isMobile(String input) {
        return matches(MOBILE_PATTERN, input);
    }

    public static boolean isEmail(String input) {
        return matches(EMAIL_PATTERN, input);
    }

    /**
     * 校验 18 位身份证号基础格式（仅正则，不校校验码）
     */
    public static boolean isIdCard18(String input) {
        return matches(ID_CARD_18_PATTERN, input);
    }

    /**
     * 严格校验 18 位居民身份证号真伪（正则格式 + 出生日期历法合法性 + GB 11643 第 18 位加权校验码）
     */
    public static boolean isValidIdCard18(String input) {
        if (!isIdCard18(input)) {
            return false;
        }
        String upper = input.toUpperCase(Locale.ROOT);
        // 1. 严格校验出生日期（可拦截如 20230229 等非法日期）
        try {
            LocalDate.parse(upper.substring(6, 14), STRICT_BIRTH_FMT);
        } catch (Exception e) {
            return false;
        }
        // 2. 计算前 17 位加权和并核验第 18 位校验码
        int sum = 0;
        for (int i = 0; i < 17; i++) {
            sum += (upper.charAt(i) - '0') * ID_CARD_WEIGHTS[i];
        }
        char expectedCheck = ID_CARD_CHECK_CODES[sum % 11];
        return upper.charAt(17) == expectedCheck;
    }

    /**
     * 校验银行卡号（13~19 位数字 + Luhn 模 10 算法核验）
     */
    public static boolean isBankCardLuhn(String cardNo) {
        if (cardNo == null) {
            return false;
        }
        String digits = cardNo.replaceAll("\\s+", "");
        if (digits.length() < 13 || digits.length() > 19 || !isDigitsOnly(digits)) {
            return false;
        }
        int sum = 0;
        boolean doubleDigit = false;
        for (int i = digits.length() - 1; i >= 0; i--) {
            int n = digits.charAt(i) - '0';
            if (doubleDigit) {
                n *= 2;
                if (n > 9) {
                    n -= 9;
                }
            }
            sum += n;
            doubleDigit = !doubleDigit;
        }
        return sum % 10 == 0;
    }

    public static boolean isUscc(String input) {
        return matches(USCC_PATTERN, input);
    }

    public static boolean isUsername(String input) {
        return matches(USERNAME_PATTERN, input);
    }

    /**
     * 强口令复杂度校验（不关联账号）
     */
    public static boolean isStrongPassword(String input) {
        return checkStrongPassword(input, null) == null;
    }

    /**
     * 强口令复杂度校验（含登录账号包含检查）
     */
    public static boolean isStrongPassword(String input, String userAccount) {
        return checkStrongPassword(input, userAccount) == null;
    }

    /**
     * 校验明文密码是否符合强口令策略，返回中文失败原因；校验通过返回 {@code null}。
     * <p>
     * 规则清单（安全与可用性平衡口径）：
     * 1. 长度 8~32 位，仅允许可见非空白 ASCII 字符（{@code 0x21~0x7E}）；
     * 2. 必须同时包含大写字母、小写字母、数字与 ASCII 特殊符号四类字符；
     * 3. 若提供长度 >= 3 的登录账号，禁止密码包含账号本身（忽略大小写）。
     * </p>
     */
    public static String checkStrongPassword(String password, String userAccount) {
        if (password == null || !matches(STRONG_PASSWORD_PATTERN, password)) {
            return "密码不符合安全策略：长度需为 8~32 位可见 ASCII 字符，且必须同时包含大写字母、小写字母、数字与特殊符号（不含空格）";
        }
        if (userAccount != null) {
            String trimmedAccount = userAccount.trim().toLowerCase(Locale.ROOT);
            if (trimmedAccount.length() >= 3 && password.toLowerCase(Locale.ROOT).contains(trimmedAccount)) {
                return "密码不符合安全策略：不得包含登录账号";
            }
        }
        return null;
    }

    public static boolean isIpv4(String input) {
        return matches(IPV4_PATTERN, input);
    }

    public static boolean isHttpUrl(String input) {
        return matches(HTTP_URL_PATTERN, input);
    }

    public static boolean isChineseOnly(String input) {
        return matches(CHINESE_ONLY_PATTERN, input);
    }

    public static boolean isDigitsOnly(String input) {
        return matches(DIGITS_ONLY_PATTERN, input);
    }

    /**
     * 完整用法演示示例（可直接运行）
     */
    public static void main(String[] args) {
        System.out.println("手机号校验      : " + isMobile("13812345678"));
        System.out.println("邮箱校验        : " + isEmail("dev@tpcm.local"));
        System.out.println("强口令校验      : " + isStrongPassword("Trust@14723"));
        System.out.println("18位身份证真伪  : " + isValidIdCard18("11010519491231002X"));
        System.out.println("非法闰日身份证  : " + isValidIdCard18("11010520230229002X"));
        System.out.println("银行卡 Luhn 校验: " + isBankCardLuhn("6222021001112223331"));
    }
}
