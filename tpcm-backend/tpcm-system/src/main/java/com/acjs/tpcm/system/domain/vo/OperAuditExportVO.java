package com.acjs.tpcm.system.domain.vo;

import cn.idev.excel.annotation.ExcelProperty;

/**
 * 操作审计日志流式 Excel 导出模型
 */
public class OperAuditExportVO {
    @ExcelProperty("链路追踪码(TraceId)")
    private String traceId;

    @ExcelProperty("业务模块")
    private String moduleTitle;

    @ExcelProperty("动作类型")
    private String actionType;

    @ExcelProperty("请求方式")
    private String httpMethod;

    @ExcelProperty("请求URI")
    private String requestUri;

    @ExcelProperty("操作身份")
    private String operUserName;

    @ExcelProperty("客户端IP")
    private String clientIp;

    @ExcelProperty("执行状态")
    private String resultLabel;

    @ExcelProperty("耗时(ms)")
    private Long costMillis;

    @ExcelProperty("操作时间")
    private String operTimeStr;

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

    public String getResultLabel() {
        return resultLabel;
    }

    public void setResultLabel(String resultLabel) {
        this.resultLabel = resultLabel;
    }

    public Long getCostMillis() {
        return costMillis;
    }

    public void setCostMillis(Long costMillis) {
        this.costMillis = costMillis;
    }

    public String getOperTimeStr() {
        return operTimeStr;
    }

    public void setOperTimeStr(String operTimeStr) {
        this.operTimeStr = operTimeStr;
    }
}
