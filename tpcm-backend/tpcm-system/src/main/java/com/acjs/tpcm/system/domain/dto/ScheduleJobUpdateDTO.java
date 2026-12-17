package com.acjs.tpcm.system.domain.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 定时任务受控运维编辑入参
 * <p>
 * 安全设计：刻意不包含 {@code handlerName / jobCode / jobGroup / triggerType}，
 * 物理杜绝前端篡改任务处理器 Bean 引发任意反射执行（RCE）的风险。
 * </p>
 */
public class ScheduleJobUpdateDTO {

    @NotBlank(message = "任务展示名称不能为空")
    @Size(max = 100, message = "任务名称长度不能超过 100 个字符")
    private String jobName;

    /** CRON 触发类型下的 6/7 位 Cron 表达式 */
    @Size(max = 100, message = "Cron 表达式长度不能超过 100 个字符")
    private String cronExpression;

    /** FIXED_RATE 触发类型下的固定间隔毫秒数（至少 1000ms） */
    @Min(value = 1000, message = "固定间隔周期不能小于 1000 毫秒")
    private Long intervalMillis;

    /** 透传给任务处理器的 JSON 动态入参（可为空，非空时须为合法 JSON） */
    @Size(max = 1000, message = "任务参数长度不能超过 1000 个字符")
    private String jobParams;

    /** 是否允许并发重入：0-禁止(推荐) 1-允许 */
    @Min(value = 0, message = "并发标识仅支持 0 或 1")
    @Max(value = 1, message = "并发标识仅支持 0 或 1")
    private Integer concurrentFlag;

    /** 错失补偿策略：1-忽略错失 2-立即补偿一次 3-全部补齐 */
    @Min(value = 1, message = "错失补偿策略仅支持 1~3")
    @Max(value = 3, message = "错失补偿策略仅支持 1~3")
    private Integer misfirePolicy;

    /** 失败最大重试次数（0~5） */
    @Min(value = 0, message = "重试次数不能小于 0")
    @Max(value = 5, message = "重试次数不能超过 5")
    private Integer retryMaxCount;

    @Size(max = 500, message = "备注长度不能超过 500 个字符")
    private String remarkText;

    public String getJobName() {
        return jobName;
    }

    public void setJobName(String jobName) {
        this.jobName = jobName;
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

    public String getJobParams() {
        return jobParams;
    }

    public void setJobParams(String jobParams) {
        this.jobParams = jobParams;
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

    public String getRemarkText() {
        return remarkText;
    }

    public void setRemarkText(String remarkText) {
        this.remarkText = remarkText;
    }
}
