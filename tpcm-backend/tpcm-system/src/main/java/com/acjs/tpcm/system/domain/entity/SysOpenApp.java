package com.acjs.tpcm.system.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.acjs.tpcm.framework.orm.BaseEntity;

import java.time.LocalDateTime;

/**
 * 第三方接入应用凭证表实体 (对应表 sys_open_app)
 */
@TableName("sys_open_app")
public class SysOpenApp extends BaseEntity {

    /** 第三方应用唯一 AppKey */
    private String appKey;

    /** 第三方应用名称 */
    private String appName;

    /** SM4 加密存储的 AppSecret 密文 */
    private String appSecretCipher;

    /** 允许访问的来源 IP 或 CIDR 白名单（逗号分隔，空表示不限制） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String ipWhitelist;

    /** 允许调用的 OpenAPI 权限码范围（逗号分隔，* 表示全放行） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String permCodes;

    /** 每秒限流阈值 QPS（为空或 0 表示不单独限流） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer rateLimitQps;

    /** 凭证过期时间（为空表示长期有效） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime expireTime;

    /** 启用状态（1-启用，0-停用） */
    private Integer statusFlag;

    /** 备注说明 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remarkText;

    /** 逻辑删除标识（0-未删除，删除时写入自身主键 ID） */
    @TableLogic(value = "0", delval = "id")
    private Long deletedId;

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

    public String getAppSecretCipher() {
        return appSecretCipher;
    }

    public void setAppSecretCipher(String appSecretCipher) {
        this.appSecretCipher = appSecretCipher;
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

    public Long getDeletedId() {
        return deletedId;
    }

    public void setDeletedId(Long deletedId) {
        this.deletedId = deletedId;
    }
}
