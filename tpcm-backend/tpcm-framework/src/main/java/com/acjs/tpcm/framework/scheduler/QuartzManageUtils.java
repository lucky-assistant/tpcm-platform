package com.acjs.tpcm.framework.scheduler;

import com.acjs.tpcm.common.exception.BizException;
import org.quartz.CronExpression;
import org.quartz.CronScheduleBuilder;
import org.quartz.CronTrigger;
import org.quartz.Job;
import org.quartz.JobBuilder;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.JobExecutionContext;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.SimpleScheduleBuilder;
import org.quartz.Trigger;
import org.quartz.TriggerBuilder;
import org.quartz.TriggerKey;
import org.quartz.impl.matchers.GroupMatcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Set;

/**
 * Quartz 动态定时任务全生命周期编程式管理工具类
 * <p>
 * 核心能力：
 * 1. 支持两种通用触发模式：{@code CRON}（日历表达式）与 {@code FIXED_RATE}（固定频率间隔毫秒）；
 * 2. 支持并发控制切换（禁止并发重入 vs 允许并发）与三种停机错失补偿策略（Misfire Policy 1/2/3）；
 * 3. 提供创建/覆盖更新任务、暂停任务、恢复任务、立即触发执行一次、移除任务、校验 Cron 合法性；
 * 4. 提供 {@link #rescheduleAllActiveTriggers()} 方法：当 NTP 校时服务修改了操作系统时间后自动调用，防止时钟回拨导致触发器卡死！
 * </p>
 */
@Component
public class QuartzManageUtils implements ApplicationContextAware {

    private static final Logger log = LoggerFactory.getLogger(QuartzManageUtils.class);
    private static volatile ApplicationContext springContext;

    private final Scheduler scheduler;

    /**
     * 通用定时任务注册描述参数对象
     */
    public record JobSpec(
            Long jobId,
            String jobCode,
            String jobGroup,
            String handlerName,
            String jobParams,
            String triggerType,
            String cronExpression,
            Long intervalMillis,
            boolean allowConcurrent,
            int misfirePolicy,
            int retryMaxCount,
            boolean startImmediately
    ) {
    }

    public QuartzManageUtils(Scheduler scheduler) {
        this.scheduler = scheduler;
    }

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        QuartzManageUtils.springContext = applicationContext;
    }

    public static ApplicationContext getSpringContext() {
        return springContext;
    }

    /**
     * 校验 Cron 表达式是否合法有效
     */
    public boolean isValidCron(String cronExpression) {
        return cronExpression != null && CronExpression.isValidExpression(cronExpression.trim());
    }

    /**
     * 创建或覆盖更新一个定时任务并按状态决定启动或暂停
     */
    public void createOrUpdateJob(JobSpec spec) {
        String group = (spec.jobGroup() == null || spec.jobGroup().isBlank()) ? "DEFAULT" : spec.jobGroup().trim();
        JobKey jobKey = JobKey.jobKey(spec.jobCode(), group);
        TriggerKey triggerKey = TriggerKey.triggerKey(spec.jobCode(), group);

        Class<? extends Job> jobClass = spec.allowConcurrent()
                ? QuartzJobExecutionWrapper.ConcurrentJob.class
                : QuartzJobExecutionWrapper.NonConcurrentJob.class;

        JobDataMap dataMap = new JobDataMap();
        if (spec.jobId() != null) {
            dataMap.put(QuartzJobExecutionWrapper.DATA_JOB_ID, spec.jobId());
        }
        dataMap.put(QuartzJobExecutionWrapper.DATA_JOB_CODE, spec.jobCode());
        dataMap.put(QuartzJobExecutionWrapper.DATA_HANDLER_NAME, spec.handlerName());
        dataMap.put(QuartzJobExecutionWrapper.DATA_JOB_PARAMS, spec.jobParams());
        dataMap.put(QuartzJobExecutionWrapper.DATA_RETRY_MAX, spec.retryMaxCount());

        JobDetail jobDetail = JobBuilder.newJob(jobClass)
                .withIdentity(jobKey)
                .usingJobData(dataMap)
                .storeDurably()
                .build();

        Trigger trigger = buildTrigger(triggerKey, spec);

        try {
            if (scheduler.checkExists(jobKey)) {
                scheduler.deleteJob(jobKey);
            }
            scheduler.scheduleJob(jobDetail, trigger);
            if (!spec.startImmediately()) {
                scheduler.pauseJob(jobKey);
            }
            log.info("Quartz 定时任务已装配: code={}, group={}, triggerType={}, active={}",
                    spec.jobCode(), group, spec.triggerType(), spec.startImmediately());
        } catch (SchedulerException e) {
            throw new BizException("注册 Quartz 定时任务 [" + spec.jobCode() + "] 失败: " + e.getMessage());
        }
    }

    /**
     * 暂停指定定时任务
     */
    public void pauseJob(String jobCode, String jobGroup) {
        try {
            scheduler.pauseJob(JobKey.jobKey(jobCode, safeGroup(jobGroup)));
        } catch (SchedulerException e) {
            throw new BizException("暂停定时任务失败: " + e.getMessage());
        }
    }

    /**
     * 恢复已暂停的定时任务
     */
    public void resumeJob(String jobCode, String jobGroup) {
        try {
            scheduler.resumeJob(JobKey.jobKey(jobCode, safeGroup(jobGroup)));
        } catch (SchedulerException e) {
            throw new BizException("恢复定时任务失败: " + e.getMessage());
        }
    }

    /**
     * 立即手动触发执行一次（不影响原有的定时周期状态）
     */
    public void triggerOnce(String jobCode, String jobGroup) {
        try {
            scheduler.triggerJob(JobKey.jobKey(jobCode, safeGroup(jobGroup)));
        } catch (SchedulerException e) {
            throw new BizException("立即触发定时任务失败: " + e.getMessage());
        }
    }

    /**
     * 彻底移除指定定时任务
     */
    public void deleteJob(String jobCode, String jobGroup) {
        try {
            scheduler.deleteJob(JobKey.jobKey(jobCode, safeGroup(jobGroup)));
        } catch (SchedulerException e) {
            throw new BizException("删除定时任务失败: " + e.getMessage());
        }
    }

    /**
     * 定时任务运行时状态快照
     */
    public record JobRuntimeInfo(
            String jobCode,
            String jobGroup,
            String triggerState,
            String cronExpression,
            LocalDateTime previousFireTime,
            LocalDateTime nextFireTime
    ) {
    }

    /**
     * 判断指定定时任务是否已在调度器中注册
     */
    public boolean exists(String jobCode, String jobGroup) {
        try {
            return scheduler.checkExists(JobKey.jobKey(jobCode, safeGroup(jobGroup)));
        } catch (SchedulerException e) {
            return false;
        }
    }

    /**
     * 查询指定定时任务触发器的实时状态（NONE / NORMAL / PAUSED / COMPLETE / ERROR / BLOCKED）
     */
    public Trigger.TriggerState getJobState(String jobCode, String jobGroup) {
        try {
            return scheduler.getTriggerState(TriggerKey.triggerKey(jobCode, safeGroup(jobGroup)));
        } catch (SchedulerException e) {
            throw new BizException("查询定时任务状态失败: " + e.getMessage());
        }
    }

    /**
     * 查询指定定时任务的下一次预计触发时间
     */
    public LocalDateTime getNextFireTime(String jobCode, String jobGroup) {
        try {
            Trigger trigger = scheduler.getTrigger(TriggerKey.triggerKey(jobCode, safeGroup(jobGroup)));
            Date next = (trigger == null) ? null : trigger.getNextFireTime();
            return next == null ? null : com.acjs.tpcm.common.utils.DateTimeUtils.fromLegacyDate(next);
        } catch (SchedulerException e) {
            throw new BizException("查询下次触发时间失败: " + e.getMessage());
        }
    }

    /**
     * 查询指定定时任务的上一次实际触发时间
     */
    public LocalDateTime getPreviousFireTime(String jobCode, String jobGroup) {
        try {
            Trigger trigger = scheduler.getTrigger(TriggerKey.triggerKey(jobCode, safeGroup(jobGroup)));
            Date prev = (trigger == null) ? null : trigger.getPreviousFireTime();
            return prev == null ? null : com.acjs.tpcm.common.utils.DateTimeUtils.fromLegacyDate(prev);
        } catch (SchedulerException e) {
            throw new BizException("查询上次触发时间失败: " + e.getMessage());
        }
    }

    /**
     * 列出调度器中全部已注册任务的实时运行状态快照
     */
    public List<JobRuntimeInfo> listAllJobs() {
        try {
            Set<JobKey> jobKeys = scheduler.getJobKeys(GroupMatcher.anyJobGroup());
            if (jobKeys == null || jobKeys.isEmpty()) {
                return Collections.emptyList();
            }
            List<JobRuntimeInfo> list = new ArrayList<>(jobKeys.size());
            for (JobKey jk : jobKeys) {
                TriggerKey tk = TriggerKey.triggerKey(jk.getName(), jk.getGroup());
                Trigger trigger = scheduler.getTrigger(tk);
                Trigger.TriggerState state = scheduler.getTriggerState(tk);
                String cron = (trigger instanceof CronTrigger ct) ? ct.getCronExpression() : null;
                LocalDateTime prev = (trigger == null || trigger.getPreviousFireTime() == null)
                        ? null : com.acjs.tpcm.common.utils.DateTimeUtils.fromLegacyDate(trigger.getPreviousFireTime());
                LocalDateTime next = (trigger == null || trigger.getNextFireTime() == null)
                        ? null : com.acjs.tpcm.common.utils.DateTimeUtils.fromLegacyDate(trigger.getNextFireTime());
                list.add(new JobRuntimeInfo(jk.getName(), jk.getGroup(), state.name(), cron, prev, next));
            }
            return list;
        } catch (SchedulerException e) {
            throw new BizException("查询全部定时任务状态失败: " + e.getMessage());
        }
    }

    /**
     * 列出当前瞬间正在执行中的任务编码列表
     */
    public List<String> listRunningJobs() {
        try {
            List<JobExecutionContext> executing = scheduler.getCurrentlyExecutingJobs();
            if (executing == null || executing.isEmpty()) {
                return Collections.emptyList();
            }
            return executing.stream()
                    .map(ctx -> ctx.getJobDetail().getKey().getGroup() + ":" + ctx.getJobDetail().getKey().getName())
                    .toList();
        } catch (SchedulerException e) {
            throw new BizException("查询运行中定时任务失败: " + e.getMessage());
        }
    }

    /**
     * 仅动态更新已有 CRON 任务的触发表达式（保留原有暂停状态与错失补偿策略）
     */
    public void rescheduleCronJob(String jobCode, String jobGroup, String newCronExpression) {
        if (!CronUtils.isValid(newCronExpression)) {
            throw new BizException("Cron 表达式非法: " + CronUtils.getInvalidMessage(newCronExpression));
        }
        TriggerKey tk = TriggerKey.triggerKey(jobCode, safeGroup(jobGroup));
        try {
            Trigger oldTrigger = scheduler.getTrigger(tk);
            if (oldTrigger == null) {
                throw new BizException("定时任务触发器不存在: " + jobCode);
            }
            Trigger.TriggerState oldState = scheduler.getTriggerState(tk);
            CronScheduleBuilder builder = CronScheduleBuilder.cronSchedule(newCronExpression.trim());
            int misfireInstruction = oldTrigger.getMisfireInstruction();
            if (misfireInstruction == CronTrigger.MISFIRE_INSTRUCTION_FIRE_ONCE_NOW) {
                builder = builder.withMisfireHandlingInstructionFireAndProceed();
            } else if (misfireInstruction == Trigger.MISFIRE_INSTRUCTION_IGNORE_MISFIRE_POLICY) {
                builder = builder.withMisfireHandlingInstructionIgnoreMisfires();
            } else {
                builder = builder.withMisfireHandlingInstructionDoNothing();
            }
            TriggerBuilder<CronTrigger> tb = TriggerBuilder.newTrigger()
                    .withIdentity(tk)
                    .withSchedule(builder);
            // 原任务处于暂停态时延后 5 秒起步再重新挂起，避免 rescheduleJob 与 pauseTrigger 间隙误触发一次
            if (oldState == Trigger.TriggerState.PAUSED) {
                tb.startAt(new Date(System.currentTimeMillis() + 5_000L));
            }
            Trigger newTrigger = tb.build();
            scheduler.rescheduleJob(tk, newTrigger);
            if (oldState == Trigger.TriggerState.PAUSED) {
                scheduler.pauseTrigger(tk);
            }
        } catch (SchedulerException e) {
            throw new BizException("更新任务 Cron 表达式失败: " + e.getMessage());
        }
    }

    /**
     * 中断正在执行中的指定任务（要求对应任务支持中断）
     */
    public boolean interruptJob(String jobCode, String jobGroup) {
        try {
            return scheduler.interrupt(JobKey.jobKey(jobCode, safeGroup(jobGroup)));
        } catch (SchedulerException e) {
            throw new BizException("中断定时任务失败: " + e.getMessage());
        }
    }

    public void pauseAll() {
        try {
            scheduler.pauseAll();
        } catch (SchedulerException e) {
            throw new BizException("暂停全部定时任务失败: " + e.getMessage());
        }
    }

    public void resumeAll() {
        try {
            scheduler.resumeAll();
        } catch (SchedulerException e) {
            throw new BizException("恢复全部定时任务失败: " + e.getMessage());
        }
    }

    public boolean isSchedulerRunning() {
        try {
            return scheduler.isStarted() && !scheduler.isInStandbyMode() && !scheduler.isShutdown();
        } catch (SchedulerException e) {
            return false;
        }
    }

    /**
     * 系统时钟变更后重对齐所有活跃触发器（供时钟校时服务回调）：
     * Quartz 触发器依赖系统挂钟计算 nextFireTime，一旦宿主机时间大幅回拨，
     * 若不重对齐，调度器会一直等待旧的未来时间点，导致全部定时任务假死停摆。
     */
    public void rescheduleAllActiveTriggers() {
        try {
            Set<TriggerKey> triggerKeys = scheduler.getTriggerKeys(GroupMatcher.anyTriggerGroup());
            int refreshedCount = 0;
            Date futureStart = new Date(System.currentTimeMillis() + 1000L);
            for (TriggerKey tk : triggerKeys) {
                Trigger.TriggerState state = scheduler.getTriggerState(tk);
                // 仅重对齐 NORMAL 状态触发器，跳过 BLOCKED（正在执行中的非并发任务）避免干扰并发锁
                if (state == Trigger.TriggerState.NORMAL) {
                    Trigger oldTrigger = scheduler.getTrigger(tk);
                    if (oldTrigger != null) {
                        Trigger refreshed = oldTrigger.getTriggerBuilder().startAt(futureStart).build();
                        scheduler.rescheduleJob(tk, refreshed);
                        refreshedCount++;
                    }
                }
            }
            log.info("系统时钟同步后已完成全部活跃 Quartz 触发器重对齐，共刷新 {} 个触发器", refreshedCount);
        } catch (SchedulerException e) {
            log.warn("重对齐 Quartz 触发器异常: {}", e.getMessage());
        }
    }

    private Trigger buildTrigger(TriggerKey triggerKey, JobSpec spec) {
        String type = (spec.triggerType() == null || spec.triggerType().isBlank())
                ? "CRON" : spec.triggerType().trim().toUpperCase();
        // 非立即启动任务延后 5 秒起步再由 pauseJob 挂起，避免 scheduleJob 与 pauseJob 间隙误触发一次
        Date safeStart = spec.startImmediately() ? new Date() : new Date(System.currentTimeMillis() + 5_000L);
        if ("CRON".equals(type)) {
            if (!isValidCron(spec.cronExpression())) {
                throw new BizException("定时任务 [" + spec.jobCode() + "] Cron 表达式非法: " + spec.cronExpression());
            }
            CronScheduleBuilder cronBuilder = CronScheduleBuilder.cronSchedule(spec.cronExpression().trim());
            // 错失补偿策略：1-忽略错失按正常下一次触发(默认推荐) 2-立即补偿触发一次 3-全部补齐
            cronBuilder = switch (spec.misfirePolicy()) {
                case 2 -> cronBuilder.withMisfireHandlingInstructionFireAndProceed();
                case 3 -> cronBuilder.withMisfireHandlingInstructionIgnoreMisfires();
                default -> cronBuilder.withMisfireHandlingInstructionDoNothing();
            };
            return TriggerBuilder.newTrigger()
                    .withIdentity(triggerKey)
                    .startAt(safeStart)
                    .withSchedule(cronBuilder)
                    .build();
        } else if ("FIXED_RATE".equals(type)) {
            long interval = (spec.intervalMillis() == null || spec.intervalMillis() < 100L) ? 60_000L : spec.intervalMillis();
            SimpleScheduleBuilder simpleBuilder = SimpleScheduleBuilder.simpleSchedule()
                    .withIntervalInMilliseconds(interval)
                    .repeatForever();
            simpleBuilder = switch (spec.misfirePolicy()) {
                case 2 -> simpleBuilder.withMisfireHandlingInstructionFireNow();
                case 3 -> simpleBuilder.withMisfireHandlingInstructionIgnoreMisfires();
                default -> simpleBuilder.withMisfireHandlingInstructionNextWithRemainingCount();
            };
            return TriggerBuilder.newTrigger()
                    .withIdentity(triggerKey)
                    .withSchedule(simpleBuilder)
                    .startAt(safeStart)
                    .build();
        } else {
            throw new BizException("不支持的定时任务触发类型: " + spec.triggerType() + "（仅支持 CRON / FIXED_RATE）");
        }
    }

    private String safeGroup(String g) {
        return (g == null || g.isBlank()) ? "DEFAULT" : g.trim();
    }
}
