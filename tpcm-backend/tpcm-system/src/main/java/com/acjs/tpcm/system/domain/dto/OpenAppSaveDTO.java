package com.acjs.tpcm.system.domain.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.time.LocalDateTime;

/**
 * 第三方接入应用凭证新增/修改入参（仅 appName 必填，其余 4 项高级策略选填）
 */
public class OpenAppSaveDTO {
    private Long id;

    @NotBlank(message = "第三方应用名称不能为空")
    @Size(max = 100, message = "第三方应用名称不能超过100个字符")
    private String appName;

    /** 选填：允许调用的来源 IP 或 CIDR 白名单（留空代表不限 IP） */
    @Size(max = 500, message = "IP 白名单长度不能超过500个字符")
    private String ipWhitelist;

    /** 选填：允许调用的 OpenAPI 权限码范围（配置 * 代表开放全部 OpenAPI 接口，留空代表未授权带 Scope 要求的接口） */
    @Size(max = 1000, message = "权限范围长度不能超过1000个字符")
    private String permCodes;

    /** 选填：每秒最大请求次数 QPS（留空或 0 代表不单独限流） */
    @Min(value = 0, message = "QPS 限流阈值不能为负数")
    private Integer rateLimitQps;

    /** 选填：凭证过期时间（留空代表长期有效） */
    private LocalDateTime expireTime;

    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer statusFlag = 1;
    @Size(max = 500, message = "备注不能超过500个字符")
    private String remarkText;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getAppName() {
        return appName;
    }

    public void setAppName(String appName) {
        this.appName = appName;
    }

    public String getIpWhitelist() {
        return ipWhitelist;
    }

    public void setIpWhitelist(String ipWhitelist) {
        this.ipWhitelist = ipWhitelist;
    }

    public String getPermCodes() {
        return permCodes;
    }

    public void setPermCodes(String permCodes) {
        this.permCodes = permCodes;
    }

    public Integer getRateLimitQps() {
        return rateLimitQps;
    }

    public void setRateLimitQps(Integer rateLimitQps) {
        this.rateLimitQps = rateLimitQps;
    }

    public LocalDateTime getExpireTime() {
        return expireTime;
    }

    public void setExpireTime(LocalDateTime expireTime) {
        this.expireTime = expireTime;
    }

    public Integer getStatusFlag() {
        return statusFlag;
    }

    public void setStatusFlag(Integer statusFlag) {
        this.statusFlag = statusFlag;
    }

    public String getRemarkText() {
        return remarkText;
    }

    public void setRemarkText(String remarkText) {
        this.remarkText = remarkText;
    }
}
