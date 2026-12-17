package com.acjs.tpcm.system.domain.vo;

import java.time.LocalDateTime;

/**
 * 定时任务运维视图对象（合并数据库持久化配置、最近执行快照与 Quartz 实时触发状态）
 */
public class ScheduleJobVO {

    private Long id;
    private String jobCode;
    private String jobName;
    private String jobGroup;
    /** 后端固定 Spring Bean 处理器名称（前端仅只读展示，禁止修改） */
    private String handlerName;
    private String jobParams;
    private String triggerType;
    private String cronExpression;
    private Long intervalMillis;
    private Integer concurrentFlag;
    private Integer misfirePolicy;
    private Integer retryMaxCount;
    private Integer jobStatus;
    /** Quartz 实时触发器状态（NORMAL / PAUSED / BLOCKED / NONE 等） */
    private String runtimeState;
    /** 预计下一次触发时间 */
    private LocalDateTime nextFireTime;
    private LocalDateTime lastRunTime;
    private Integer lastExecStatus;
    private Long lastCostMillis;
    private String lastErrorMsg;
    private String remarkText;
    private LocalDateTime updateTime;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getJobCode() {
        return jobCode;
    }

    public void setJobCode(String jobCode) {
        this.jobCode = jobCode;
    }

    public String getJobName() {
        return jobName;
    }

    public void setJobName(String jobName) {
        this.jobName = jobName;
    }

    public String getJobGroup() {
        return jobGroup;
    }

    public void setJobGroup(String jobGroup) {
        this.jobGroup = jobGroup;
    }

    public String getHandlerName() {
        return handlerName;
    }

    public void setHandlerName(String handlerName) {
        this.handlerName = handlerName;
    }

    public String getJobParams() {
        return jobParams;
    }

    public void setJobParams(String jobParams) {
        this.jobParams = jobParams;
    }

    public String getTriggerType() {
        return triggerType;
    }

    public void setTriggerType(String triggerType) {
        this.triggerType = triggerType;
    }

    public String getCronExpression() {
        return cronExpression;
    }

    public void setCronExpression(String cronExpression) {
        this.cronExpression = cronExpression;
    }

    public Long getIntervalMillis() {
        return intervalMillis;
    }

    public void setIntervalMillis(Long intervalMillis) {
        this.intervalMillis = intervalMillis;
    }

    public Integer getConcurrentFlag() {
        return concurrentFlag;
    }

    public void setConcurrentFlag(Integer concurrentFlag) {
        this.concurrentFlag = concurrentFlag;
    }

    public Integer getMisfirePolicy() {
        return misfirePolicy;
    }

    public void setMisfirePolicy(Integer misfirePolicy) {
        this.misfirePolicy = misfirePolicy;
    }

    public Integer getRetryMaxCount() {
        return retryMaxCount;
    }

    public void setRetryMaxCount(Integer retryMaxCount) {
        this.retryMaxCount = retryMaxCount;
    }

    public Integer getJobStatus() {
        return jobStatus;
    }

    public void setJobStatus(Integer jobStatus) {
        this.jobStatus = jobStatus;
    }

    public String getRuntimeState() {
        return runtimeState;
    }

    public void setRuntimeState(String runtimeState) {
        this.runtimeState = runtimeState;
    }

    public LocalDateTime getNextFireTime() {
        return nextFireTime;
    }

    public void setNextFireTime(LocalDateTime nextFireTime) {
        this.nextFireTime = nextFireTime;
    }

    public LocalDateTime getLastRunTime() {
        return lastRunTime;
    }

    public void setLastRunTime(LocalDateTime lastRunTime) {
        this.lastRunTime = lastRunTime;
    }

    public Integer getLastExecStatus() {
        return lastExecStatus;
    }

    public void setLastExecStatus(Integer lastExecStatus) {
        this.lastExecStatus = lastExecStatus;
    }

    public Long getLastCostMillis() {
        return lastCostMillis;
    }

    public void setLastCostMillis(Long lastCostMillis) {
        this.lastCostMillis = lastCostMillis;
    }

    public String getLastErrorMsg() {
        return lastErrorMsg;
    }

    public void setLastErrorMsg(String lastErrorMsg) {
        this.lastErrorMsg = lastErrorMsg;
    }

    public String getRemarkText() {
        return remarkText;
    }

    public void setRemarkText(String remarkText) {
        this.remarkText = remarkText;
    }

    public LocalDateTime getUpdateTime() {
        return updateTime;
    }

    public void setUpdateTime(LocalDateTime updateTime) {
        this.updateTime = updateTime;
    }
}
