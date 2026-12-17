package com.acjs.tpcm.system.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 登录安全审计日志表实体 (对应表 sys_login_audit)
 */
@TableName("sys_login_audit")
public class SysLoginAudit {

    /** 登录审计主键ID */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 全链路追踪码 TraceId */
    private String traceId;

    /** 登录目标账号 */
    private String userAccount;

    /** 安全事件编码（对应字典 sys_login_event，如 LOGIN_OK / PWD_ERR / ACCOUNT_LOCKED / SESSION_EXPIRED / LOGOUT） */
    private String eventType;

    /** 来源客户端 IP */
    private String clientIp;

    /** 客户端浏览器 User-Agent */
    private String userAgent;

    /** 认证结果状态（1-通过，0-拦截/失败） */
    private Integer resultStatus;

    /** 事件详细说明 */
    private String detailMsg;

    /** 事件发生时间 */
    private LocalDateTime eventTime;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public String getUserAccount() {
        return userAccount;
    }

    public void setUserAccount(String userAccount) {
        this.userAccount = userAccount;
    }

    public String getEventType() {
        return eventType;
    }

    public void setEventType(String eventType) {
        this.eventType = eventType;
    }

    public String getClientIp() {
        return clientIp;
    }

    public void setClientIp(String clientIp) {
        this.clientIp = clientIp;
    }

    public String getUserAgent() {
        return userAgent;
    }

    public void setUserAgent(String userAgent) {
        this.userAgent = userAgent;
    }

    public Integer getResultStatus() {
        return resultStatus;
    }

    public void setResultStatus(Integer resultStatus) {
        this.resultStatus = resultStatus;
    }

    public String getDetailMsg() {
        return detailMsg;
    }

    public void setDetailMsg(String detailMsg) {
        this.detailMsg = detailMsg;
    }

    public LocalDateTime getEventTime() {
        return eventTime;
    }

    public void setEventTime(LocalDateTime eventTime) {
        this.eventTime = eventTime;
    }
}
