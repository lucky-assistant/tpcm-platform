package com.acjs.tpcm.system.domain.dto;

import com.acjs.tpcm.common.model.PageQuery;

/**
 * 登录安全审计日志分页检索入参
 */
public class LoginAuditQueryDTO extends PageQuery {
    private String userAccount;
    private String eventType;
    private Integer resultStatus;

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

    public Integer getResultStatus() {
        return resultStatus;
    }

    public void setResultStatus(Integer resultStatus) {
        this.resultStatus = resultStatus;
    }
}
