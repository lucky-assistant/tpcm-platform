package com.acjs.tpcm.common.utils;

/**
 * 通用敏感数据静态脱敏掩码工具类（纯 JDK 实现，零框架耦合）
 * <p>
 * 既可供业务代码与日志输出直接静态调用，也是 {@link com.acjs.tpcm.common.sensitive.SensitiveStrategy} 注解脱敏的统一底层实现，
 * 确保序列化自动脱敏与手工代码脱敏规则 100% 一致。
 * </p>
 */
public final class DesensitizeUtils {

    private DesensitizeUtils() {
    }

    /**
     * 手机号脱敏：保留前 3 位与后 4 位（如 {@code 138****5678}）
     */
    public static String phone(String raw) {
        return maskMiddle(raw, 3, 4);
    }

    /**
     * 固定电话脱敏：保留区号前缀与末 4 位（如 {@code 010-****1234}）
     */
    public static String fixedPhone(String raw) {
        if (StringUtils.isBlank(raw)) {
            return raw;
        }
        int dashIdx = raw.indexOf('-');
        if (dashIdx > 0 && raw.length() > dashIdx + 5) {
            return maskMiddle(raw, dashIdx + 1, 4);
        }
        return maskMiddle(raw, 0, 4);
    }

    /**
     * 电子邮箱脱敏：保留首字符与 {@code @} 后域名（如 {@code z****@example.com}）
     */
    public static String email(String raw) {
        if (StringUtils.isBlank(raw)) {
            return raw;
        }
        int atIdx = raw.indexOf('@');
        if (atIdx <= 1) {
            return raw;
        }
        return raw.charAt(0) + "****" + raw.substring(atIdx);
    }

    /**
     * 身份证号脱敏：保留前 4 位与后 4 位（如 {@code 1101**********1234}）
     */
    public static String idCard(String raw) {
        return maskMiddle(raw, 4, 4);
    }

    /**
     * 银行卡号脱敏：保留前 4 位与后 4 位（如 {@code 6222********1234}）
     */
    public static String bankCard(String raw) {
        return maskMiddle(raw, 4, 4);
    }

    /**
     * 中文姓名脱敏：仅保留首字，其余字符替换为星号（如 {@code 张*} / {@code 欧**}）
     */
    public static String chineseName(String raw) {
        if (StringUtils.isBlank(raw) || raw.length() <= 1) {
            return raw;
        }
        return raw.charAt(0) + "*".repeat(raw.length() - 1);
    }

    /**
     * 联系地址脱敏：保留前 6 个字符（一般含省市信息），其余掩码
     */
    public static String address(String raw) {
        if (StringUtils.isBlank(raw)) {
            return raw;
        }
        if (raw.length() <= 6) {
            return maskMiddle(raw, 2, 0);
        }
        return raw.substring(0, 6) + "******";
    }

    /**
     * 车牌号脱敏：保留前 2 位与末 2 位（如 {@code 京A***88}）
     */
    public static String carLicense(String raw) {
        return maskMiddle(raw, 2, 2);
    }

    /**
     * IPv4 地址脱敏：保留前两段（如 {@code 192.168.*.*}）
     */
    public static String ipv4(String raw) {
        if (StringUtils.isBlank(raw)) {
            return raw;
        }
        String[] parts = raw.trim().split("\\.");
        if (parts.length == 4) {
            return parts[0] + "." + parts[1] + ".*.*";
        }
        return maskMiddle(raw, 3, 2);
    }

    /**
     * 密钥 / AppSecret / Token 脱敏：长度 <= 8 全部隐藏为 {@code ******}，否则保留前 4 后 4
     */
    public static String secret(String raw) {
        if (StringUtils.isBlank(raw)) {
            return raw;
        }
        if (raw.length() <= 8) {
            return "******";
        }
        return raw.substring(0, 4) + "******" + raw.substring(raw.length() - 4);
    }

    /**
     * 通用区间掩码：保留前 {@code prefixKeep} 位与后 {@code suffixKeep} 位，中间逐位替换为 {@code *}
     */
    public static String maskMiddle(String raw, int prefixKeep, int suffixKeep) {
        if (StringUtils.isBlank(raw)) {
            return raw;
        }
        int safePre = Math.max(0, prefixKeep);
        int safeSuf = Math.max(0, suffixKeep);
        if (raw.length() <= safePre + safeSuf) {
            return raw;
        }
        int starLen = raw.length() - safePre - safeSuf;
        return raw.substring(0, safePre) + "*".repeat(starLen) + raw.substring(raw.length() - safeSuf);
    }

    /**
     * 完整用法演示示例（可直接运行）
     */
    public static void main(String[] args) {
        System.out.println("手机号 : " + phone("13812345678"));
        System.out.println("固话   : " + fixedPhone("010-88881234"));
        System.out.println("邮箱   : " + email("zhangsan@tpcm.local"));
        System.out.println("身份证 : " + idCard("11010519900307123X"));
        System.out.println("银行卡 : " + bankCard("6222021234567890123"));
        System.out.println("姓名   : " + chineseName("欧阳修"));
        System.out.println("地址   : " + address("北京市海淀区中关村南大街1号院"));
        System.out.println("车牌   : " + carLicense("京A88888"));
        System.out.println("IPv4   : " + ipv4("192.168.10.25"));
        System.out.println("密钥   : " + secret("sk_9f8e7d6c5b4a3210"));
    }
}
