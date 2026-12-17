package com.acjs.tpcm.system.domain.vo;

import com.acjs.tpcm.common.sensitive.Sensitive;
import com.acjs.tpcm.common.sensitive.SensitiveStrategy;

import java.time.LocalDateTime;

/**
 * 第三方应用凭证列表展示视图（使用 @Sensitive 自动脱敏展示密钥预览）
 */
public class OpenAppVO {
    private Long id;
    private String appKey;
    private String appName;

    @Sensitive(SensitiveStrategy.SECRET)
    private String appSecretPreview;

    private String ipWhitelist;
    private String permCodes;
    private Integer rateLimitQps;
    private LocalDateTime expireTime;
    private Integer statusFlag;
    private String remarkText;
    private LocalDateTime createTime;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getAppKey() {
        return appKey;
    }

    public void setAppKey(String appKey) {
        this.appKey = appKey;
    }

    public String getAppName() {
        return appName;
    }

    public void setAppName(String appName) {
        this.appName = appName;
    }

    public String getAppSecretPreview() {
        return appSecretPreview;
    }

    public void setAppSecretPreview(String appSecretPreview) {
        this.appSecretPreview = appSecretPreview;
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

    public LocalDateTime getCreateTime() {
        return createTime;
    }

    public void setCreateTime(LocalDateTime createTime) {
        this.createTime = createTime;
    }
}
