package com.acjs.tpcm.common.sensitive;

import com.acjs.tpcm.common.utils.DesensitizeUtils;

import java.util.function.UnaryOperator;

/**
 * 敏感数据返回前端自动脱敏掩码策略枚举
 * <p>
 * 配合 {@link Sensitive} 注解使用，在 JSON 序列化 VO 时自动对敏感字符串做掩码处理；
 * 底层全部委托 {@link DesensitizeUtils}，保证注解脱敏与手工静态脱敏口径 100% 一致。
 * </p>
 */
public enum SensitiveStrategy {

    /**
     * 手机号码脱敏：保留前 3 位与后 4 位，例如 138****5678
     */
    PHONE(DesensitizeUtils::phone),

    /**
     * 固定电话脱敏：保留区号前缀与后 4 位，例如 010-****1234
     */
    FIXED_PHONE(DesensitizeUtils::fixedPhone),

    /**
     * 电子邮箱脱敏：保留首字符与 @ 后域名，例如 z****@example.com
     */
    EMAIL(DesensitizeUtils::email),

    /**
     * 身份证号脱敏：保留前 4 位与后 4 位，例如 1101**********1234
     */
    ID_CARD(DesensitizeUtils::idCard),

    /**
     * 银行卡号脱敏：保留前 4 位与后 4 位，例如 6222********1234
     */
    BANK_CARD(DesensitizeUtils::bankCard),

    /**
     * 密钥/凭证脱敏：保留前 4 位与后 4 位，中间固定掩码，例如 ak_f******89a2
     */
    SECRET(DesensitizeUtils::secret),

    /**
     * 中文姓名脱敏：仅保留首字，其余字符替换为星号，例如 张* / 欧**
     */
    CHINESE_NAME(DesensitizeUtils::chineseName),

    /**
     * 联系地址脱敏：保留前 6 字符，其余掩码
     */
    ADDRESS(DesensitizeUtils::address),

    /**
     * 车牌号脱敏：保留前 2 位与后 2 位，例如 京A***88
     */
    CAR_LICENSE(DesensitizeUtils::carLicense),

    /**
     * IPv4 地址脱敏：保留前两段，例如 192.168.*.*
     */
    IPV4(DesensitizeUtils::ipv4);

    private final UnaryOperator<String> desensitizer;

    SensitiveStrategy(UnaryOperator<String> desensitizer) {
        this.desensitizer = desensitizer;
    }

    /**
     * 对输入字符串执行脱敏掩码
     *
     * @param raw 原始字符串
     * @return 脱敏后字符串（空值原样返回）
     */
    public String apply(String raw) {
        if (raw == null || raw.isBlank()) {
            return raw;
        }
        return desensitizer.apply(raw);
    }
}
