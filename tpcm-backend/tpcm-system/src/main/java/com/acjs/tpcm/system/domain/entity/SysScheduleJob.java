package com.acjs.tpcm.system.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.acjs.tpcm.framework.orm.BaseEntity;

import java.time.LocalDateTime;

/**
 * 通用定时任务管理表实体 (对应表 sys_schedule_job)
 */
@TableName("sys_schedule_job")
public class SysScheduleJob extends BaseEntity {

    /** 任务唯一编码 */
    private String jobCode;

    /** 任务中文名称 */
    private String jobName;

    /** 任务分组名称 */
    private String jobGroup;

    /** 绑定的 Spring Bean 处理器名称（固定只读，禁止动态修改） */
    private String handlerName;

    /** 任务执行 JSON 动态参数 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String jobParams;

    /** 触发类型（CRON / FIXED_RATE） */
    private String triggerType;

    /** Cron 表达式（triggerType 为 CRON 时有效） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String cronExpression;

    /** 固定执行间隔毫秒数（triggerType 为 FIXED_RATE 时有效） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long intervalMillis;

    /** 并发控制标记（0-禁止并发，1-允许并发） */
    private Integer concurrentFlag;

    /** 错失触发补偿策略（1-忽略错失等待下次，2-立即补偿执行一次） */
    private Integer misfirePolicy;

    /** 失败最大重试次数 */
    private Integer retryMaxCount;

    /** 任务启用状态（1-启用加载，0-停用） */
    private Integer jobStatus;

    /** 最近一次执行时间 */
    private LocalDateTime lastRunTime;

    /** 最近一次执行状态（1-成功，0-失败） */
    private Integer lastExecStatus;

    /** 最近一次执行耗时（毫秒） */
    private Long lastCostMillis;

    /** 最近一次异常摘要 */
    private String lastErrorMsg;

    /** 任务用途备注说明 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remarkText;

    /** 逻辑删除标识（0-未删除，删除时写入自身主键 ID） */
    @TableLogic(value = "0", delval = "id")
    private Long deletedId;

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

    public Long getDeletedId() {
        return deletedId;
    }

    public void setDeletedId(Long deletedId) {
        this.deletedId = deletedId;
    }
}
