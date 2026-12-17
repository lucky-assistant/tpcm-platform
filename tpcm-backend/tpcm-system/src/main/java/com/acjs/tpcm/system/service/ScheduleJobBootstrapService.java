package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.acjs.tpcm.framework.scheduler.QuartzJobExecutionWrapper.JobExecutionSnapshotEvent;
import com.acjs.tpcm.framework.scheduler.QuartzManageUtils;
import com.acjs.tpcm.framework.scheduler.QuartzManageUtils.JobSpec;
import com.acjs.tpcm.system.domain.entity.SysScheduleJob;
import com.acjs.tpcm.system.mapper.SysScheduleJobMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 定时任务启动自动装配与运行状态快照回写服务
 * <p>
 * 生命周期说明：
 * 1. 项目启动就绪时自动执行 {@link #run(ApplicationArguments)}，扫描 {@code sys_schedule_job} 表中所有未删除记录；
 * 2. 对 {@code job_status == 1} 的任务自动注册进 Quartz 并启动运行；{@code job_status == 0} 的跳过或从调度器卸载；
 * 3. 运行时可通过管理端（{@code SysScheduleJobController}）动态增删改启停，并通过 Redis Pub/Sub 触发集群重载；
 * 4. 每次任务执行完毕后异步接收 {@link JobExecutionSnapshotEvent}，更新主表的最近执行时间、状态与耗时快照。
 * </p>
 */
@Service
public class ScheduleJobBootstrapService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(ScheduleJobBootstrapService.class);

    private final SysScheduleJobMapper scheduleJobMapper;
    private final QuartzManageUtils quartzManageUtils;

    public ScheduleJobBootstrapService(SysScheduleJobMapper scheduleJobMapper, QuartzManageUtils quartzManageUtils) {
        this.scheduleJobMapper = scheduleJobMapper;
        this.quartzManageUtils = quartzManageUtils;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            reloadAllJobsFromDatabase();
        } catch (Exception e) {
            // 若首次启动时数据库尚未导入 SQL，打印友好提示而不中断整个 Web 服务启动排障
            log.warn("启动加载 sys_schedule_job 定时任务表异常（请确认已导入 SQL 初始化脚本）: {}", e.getMessage());
        }
    }

    /**
     * 从数据库全量读取并同步注册所有启用的定时任务（供启动阶段及集群同步监听调用）
     */
    public synchronized void reloadAllJobsFromDatabase() {
        List<SysScheduleJob> jobs = scheduleJobMapper.selectList(null);
        Set<String> activeKeys = new HashSet<>();
        int startedCount = 0;
        for (SysScheduleJob job : jobs) {
            String group = (job.getJobGroup() == null || job.getJobGroup().isBlank()) ? "DEFAULT" : job.getJobGroup().trim();
            String identity = group + ":" + job.getJobCode();
            try {
                if (job.getJobStatus() == null || job.getJobStatus() != 1) {
                    if (quartzManageUtils.exists(job.getJobCode(), group)) {
                        quartzManageUtils.deleteJob(job.getJobCode(), group);
                        log.info("已卸载已停用定时任务: {}", identity);
                    }
                    continue;
                }
                JobSpec spec = new JobSpec(
                        job.getId(),
                        job.getJobCode(),
                        group,
                        job.getHandlerName(),
                        job.getJobParams(),
                        job.getTriggerType(),
                        job.getCronExpression(),
                        job.getIntervalMillis(),
                        job.getConcurrentFlag() != null && job.getConcurrentFlag() == 1,
                        job.getMisfirePolicy() == null ? 1 : job.getMisfirePolicy(),
                        job.getRetryMaxCount() == null ? 0 : job.getRetryMaxCount(),
                        true);
                // 先登记启用身份，再装配调度，防止单次偶发异常导致下方残留清理误删数据库内合法启用任务
                activeKeys.add(identity);
                quartzManageUtils.createOrUpdateJob(spec);
                startedCount++;
            } catch (Exception ex) {
                log.error("装配定时任务 [{}] 失败（已隔离跳过，不影响其余任务）: {}", identity, ex.getMessage());
            }
        }
        // 清理数据库中已移除但仍残留在 Quartz 内存/持久化中的旧任务
        for (QuartzManageUtils.JobRuntimeInfo runtimeJob : quartzManageUtils.listAllJobs()) {
            String identity = runtimeJob.jobGroup() + ":" + runtimeJob.jobCode();
            if (!activeKeys.contains(identity)) {
                try {
                    quartzManageUtils.deleteJob(runtimeJob.jobCode(), runtimeJob.jobGroup());
                    log.info("已清理数据库中已移除的残留 Quartz 任务: {}", identity);
                } catch (Exception ex) {
                    log.warn("清理残留 Quartz 任务 [{}] 失败: {}", identity, ex.getMessage());
                }
            }
        }
        log.info("定时任务全量同步完成：数据库配置总数={}, 已激活启动任务数={}", jobs.size(), startedCount);
    }

    /**
     * 异步回写定时任务最近一次运行状态快照到主表（不额外建流水表，详细日志输出至 JOB_LOGGER 滚动文件）
     */
    @Async
    @EventListener
    public void onJobExecutionFinished(JobExecutionSnapshotEvent event) {
        scheduleJobMapper.update(null, new LambdaUpdateWrapper<SysScheduleJob>()
                .eq(SysScheduleJob::getId, event.jobId())
                .set(SysScheduleJob::getLastRunTime, event.runTime())
                .set(SysScheduleJob::getLastExecStatus, event.execStatus())
                .set(SysScheduleJob::getLastCostMillis, event.costMillis())
                .set(SysScheduleJob::getLastErrorMsg, event.errorMsg()));
    }
}
