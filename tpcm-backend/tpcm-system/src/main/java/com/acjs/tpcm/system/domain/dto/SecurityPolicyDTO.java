package com.acjs.tpcm.system.domain.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 语义化口令与会话安全策略表单配置对象
 */
public class SecurityPolicyDTO {
    @NotNull(message = "密码有效周期不能为空")
    @Min(value = 0, message = "密码有效周期不能小于0（0代表永不过期）")
    @Max(value = 3650, message = "密码有效周期不能超过3650天")
    private Integer passwordCycleDays;

    @NotNull(message = "临期预警天数不能为空")
    @Min(value = 1, message = "临期预警天数最小为1天")
    @Max(value = 90, message = "临期预警天数最大为90天")
    private Integer passwordWarnDays;

    @NotNull(message = "密码连续输错锁定次数不能为空")
    @Min(value = 2, message = "密码连续输错锁定次数最小为2次")
    @Max(value = 20, message = "密码连续输错锁定次数最大为20次")
    private Integer passwordMaxRetryCount;

    @NotNull(message = "密码锁定持续分钟数不能为空")
    @Min(value = 1, message = "密码锁定时长最小为1分钟")
    @Max(value = 1440, message = "密码锁定时长最大为1440分钟")
    private Integer passwordLockMinutes;

    @NotNull(message = "单Token空闲有效时长不能为空")
    @Min(value = 5, message = "单Token空闲有效时长最小为5分钟")
    @Max(value = 10080, message = "单Token空闲有效时长最大为10080分钟")
    private Integer tokenExpireMinutes;

    @NotNull(message = "单Token绝对最大在线时长不能为空")
    @Min(value = 0, message = "单Token绝对最大在线时长不能小于0（0代表不限制）")
    @Max(value = 43200, message = "单Token绝对最大在线时长最大为43200分钟")
    private Integer tokenAbsoluteExpireMinutes;

    @NotNull(message = "活跃自动续期开关不能为空")
    private Boolean tokenIdleRenewal;

    /** 同账号仅允许单处登录开关（true-后登踢前登，false-允许多端/多IP共存） */
    private Boolean tokenSingleLogin = false;

    @NotBlank(message = "系统平台名称不能为空")
    @Size(max = 500, message = "系统平台名称长度不能超过500个字符")
    private String siteName;

    @NotBlank(message = "系统默认初始密码不能为空")
    @Size(min = 8, max = 32, message = "系统默认初始密码长度必须为8~32位")
    private String defaultInitPassword;

    public Integer getPasswordCycleDays() {
        return passwordCycleDays;
    }

    public void setPasswordCycleDays(Integer passwordCycleDays) {
        this.passwordCycleDays = passwordCycleDays;
    }

    public Integer getPasswordWarnDays() {
        return passwordWarnDays;
    }

    public void setPasswordWarnDays(Integer passwordWarnDays) {
        this.passwordWarnDays = passwordWarnDays;
    }

    public Integer getPasswordMaxRetryCount() {
        return passwordMaxRetryCount;
    }

    public void setPasswordMaxRetryCount(Integer passwordMaxRetryCount) {
        this.passwordMaxRetryCount = passwordMaxRetryCount;
    }

    public Integer getPasswordLockMinutes() {
        return passwordLockMinutes;
    }

    public void setPasswordLockMinutes(Integer passwordLockMinutes) {
        this.passwordLockMinutes = passwordLockMinutes;
    }

    public Integer getTokenExpireMinutes() {
        return tokenExpireMinutes;
    }

    public void setTokenExpireMinutes(Integer tokenExpireMinutes) {
        this.tokenExpireMinutes = tokenExpireMinutes;
    }

    public Integer getTokenAbsoluteExpireMinutes() {
        return tokenAbsoluteExpireMinutes;
    }

    public void setTokenAbsoluteExpireMinutes(Integer tokenAbsoluteExpireMinutes) {
        this.tokenAbsoluteExpireMinutes = tokenAbsoluteExpireMinutes;
    }

    public Boolean getTokenIdleRenewal() {
        return tokenIdleRenewal;
    }

    public void setTokenIdleRenewal(Boolean tokenIdleRenewal) {
        this.tokenIdleRenewal = tokenIdleRenewal;
    }

    public Boolean getTokenSingleLogin() {
        return tokenSingleLogin;
    }

    public void setTokenSingleLogin(Boolean tokenSingleLogin) {
        this.tokenSingleLogin = tokenSingleLogin;
    }

    public String getSiteName() {
        return siteName;
    }

    public void setSiteName(String siteName) {
        this.siteName = siteName;
    }

    public String getDefaultInitPassword() {
        return defaultInitPassword;
    }

    public void setDefaultInitPassword(String defaultInitPassword) {
        this.defaultInitPassword = defaultInitPassword;
    }
}
