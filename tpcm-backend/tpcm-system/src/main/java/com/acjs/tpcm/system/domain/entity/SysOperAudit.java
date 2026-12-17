package com.acjs.tpcm.system.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 系统操作审计日志表实体 (对应表 sys_oper_audit)
 */
@TableName("sys_oper_audit")
public class SysOperAudit {

    /** 审计记录主键ID */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 全链路追踪码 TraceId */
    private String traceId;

    /** 业务模块标题 */
    private String moduleTitle;

    /** 操作类型编码（对应字典 sys_audit_action，如 CREATE / UPDATE / DELETE / GRANT / EXPORT / OPENAPI） */
    private String actionType;

    /** HTTP 请求方式 */
    private String httpMethod;

    /** 请求 URI 路径 */
    private String requestUri;

    /** 操作人用户ID */
    private Long operUserId;

    /** 操作人标识（账号与姓名或第三方应用标识） */
    private String operUserName;

    /** 来源客户端 IP */
    private String clientIp;

    /** 脱敏后的请求参数 JSON 快照 */
    private String requestParam;

    /** 执行结果状态（1-成功，0-失败） */
    private Integer resultStatus;

    /** 接口执行耗时（毫秒） */
    private Long costMillis;

    /** 失败时的异常摘要信息 */
    private String errorMsg;

    /** 操作发生时间 */
    private LocalDateTime operTime;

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

    public String getModuleTitle() {
        return moduleTitle;
    }

    public void setModuleTitle(String moduleTitle) {
        this.moduleTitle = moduleTitle;
    }

    public String getActionType() {
        return actionType;
    }

    public void setActionType(String actionType) {
        this.actionType = actionType;
    }

    public String getHttpMethod() {
        return httpMethod;
    }

    public void setHttpMethod(String httpMethod) {
        this.httpMethod = httpMethod;
    }

    public String getRequestUri() {
        return requestUri;
    }

    public void setRequestUri(String requestUri) {
        this.requestUri = requestUri;
    }

    public Long getOperUserId() {
        return operUserId;
    }

    public void setOperUserId(Long operUserId) {
        this.operUserId = operUserId;
    }

    public String getOperUserName() {
        return operUserName;
    }

    public void setOperUserName(String operUserName) {
        this.operUserName = operUserName;
    }

    public String getClientIp() {
        return clientIp;
    }

    public void setClientIp(String clientIp) {
        this.clientIp = clientIp;
    }

    public String getRequestParam() {
        return requestParam;
    }

    public void setRequestParam(String requestParam) {
        this.requestParam = requestParam;
    }

    public Integer getResultStatus() {
        return resultStatus;
    }

    public void setResultStatus(Integer resultStatus) {
        this.resultStatus = resultStatus;
    }

    public Long getCostMillis() {
        return costMillis;
    }

    public void setCostMillis(Long costMillis) {
        this.costMillis = costMillis;
    }

    public String getErrorMsg() {
        return errorMsg;
    }

    public void setErrorMsg(String errorMsg) {
        this.errorMsg = errorMsg;
    }

    public LocalDateTime getOperTime() {
        return operTime;
    }

    public void setOperTime(LocalDateTime operTime) {
        this.operTime = operTime;
    }
}
