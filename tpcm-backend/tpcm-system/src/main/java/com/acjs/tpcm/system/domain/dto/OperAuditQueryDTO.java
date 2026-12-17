package com.acjs.tpcm.system.domain.dto;

import com.acjs.tpcm.common.model.PageQuery;

import java.time.LocalDateTime;

/**
 * 操作审计日志分页检索入参
 */
public class OperAuditQueryDTO extends PageQuery {
    private String moduleTitle;
    private String operUserName;
    private Integer resultStatus;
    private LocalDateTime startTime;
    private LocalDateTime endTime;

    public String getModuleTitle() {
        return moduleTitle;
    }

    public void setModuleTitle(String moduleTitle) {
        this.moduleTitle = moduleTitle;
    }

    public String getOperUserName() {
        return operUserName;
    }

    public void setOperUserName(String operUserName) {
        this.operUserName = operUserName;
    }

    public Integer getResultStatus() {
        return resultStatus;
    }

    public void setResultStatus(Integer resultStatus) {
        this.resultStatus = resultStatus;
    }

    public LocalDateTime getStartTime() {
        return startTime;
    }

    public void setStartTime(LocalDateTime startTime) {
        this.startTime = startTime;
    }

    public LocalDateTime getEndTime() {
        return endTime;
    }

    public void setEndTime(LocalDateTime endTime) {
        this.endTime = endTime;
    }
}
