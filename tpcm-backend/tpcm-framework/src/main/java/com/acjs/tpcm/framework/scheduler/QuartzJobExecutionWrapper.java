package com.acjs.tpcm.framework.scheduler;

import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.framework.cache.RedisUtils;
import org.quartz.DisallowConcurrentExecution;
import org.quartz.InterruptableJob;
import org.quartz.JobDataMap;
import org.quartz.JobExecutionContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationEventPublisher;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Quartz 定时任务统一执行包装基类（内置 {@link System#nanoTime()} 耗时测算、失败重试、可中断支持、独立日志文件输出与状态快照回写）
 * <p>
 * 为什么不建冗余的 sys_schedule_log 表：
 * 高频任务每天会产生数万条流水记录白耗磁盘 IO；本包装器将详细执行流水经 {@code JOB_LOGGER} 输出至自动按天压缩清理的滚动日志文件，
 * 并通过 {@link JobExecutionSnapshotEvent} 仅将最近一次执行结果快照轻量回写至 {@code sys_schedule_job} 主表！
 * </p>
 */
public abstract class QuartzJobExecutionWrapper implements InterruptableJob {

    private static final Logger jobLog = LoggerFactory.getLogger("JOB_LOGGER");
    private static final String FIRE_DEDUP_KEY_PREFIX = "tpcm:job:fire:";
    private static final String RUN_LOCK_KEY_PREFIX = "tpcm:job:run:";
    private static final Duration FIRE_DEDUP_TTL = Duration.ofSeconds(3);
    private static final Duration RUN_LOCK_TTL = Duration.ofMinutes(15);

    public static final String DATA_JOB_ID = "jobId";
    public static final String DATA_JOB_CODE = "jobCode";
    public static final String DATA_HANDLER_NAME = "handlerName";
    public static final String DATA_JOB_PARAMS = "jobParams";
    public static final String DATA_RETRY_MAX = "retryMaxCount";

    private final AtomicReference<Thread> executingThread = new AtomicReference<>();

    /**
     * 定时任务单次执行完成后的主表快照更新事件
     */
    public record JobExecutionSnapshotEvent(
            Long jobId,
            LocalDateTime runTime,
            int execStatus,
            long costMillis,
            String errorMsg
    ) {
    }

    /**
     * 禁止同一任务并发重入的执行子类（当 concurrent_flag = 0 时使用，推荐默认）
     */
    @DisallowConcurrentExecution
    public static class NonConcurrentJob extends QuartzJobExecutionWrapper {
    }

    /**
     * 允许并发重入的执行子类（当 concurrent_flag = 1 时使用）
     */
    public static class ConcurrentJob extends QuartzJobExecutionWrapper {
    }

    @Override
    public void interrupt() {
        Thread thread = executingThread.get();
        if (thread != null) {
            thread.interrupt();
        }
    }

    @Override
    public void execute(JobExecutionContext context) {
        JobDataMap dataMap = context.getMergedJobDataMap();
        Long jobId = dataMap.containsKey(DATA_JOB_ID) ? dataMap.getLong(DATA_JOB_ID) : null;
        String jobCode = dataMap.getString(DATA_JOB_CODE);
        String handlerName = dataMap.getString(DATA_HANDLER_NAME);
        String jobParams = dataMap.getString(DATA_JOB_PARAMS);
        int retryMax = dataMap.containsKey(DATA_RETRY_MAX) ? dataMap.getInt(DATA_RETRY_MAX) : 0;

        String jobTraceId = "job-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        MDC.put(ApiResult.TRACE_ID_KEY, jobTraceId);
        executingThread.set(Thread.currentThread());

        ApplicationContext springCtx = QuartzManageUtils.getSpringContext();
        RedisUtils redisUtils = null;
        String runLockKey = null;
        String runLockOwner = null;
        long startNano = System.nanoTime();
        LocalDateTime fireTime = LocalDateTime.now();
        int status = 1;
        String errorSummary = null;
        boolean shouldPublishSnapshot = false;

        try {
            redisUtils = (springCtx != null)
                    ? springCtx.getBeanProvider(RedisUtils.class).getIfAvailable()
                    : null;

            // 集群轻量防重与并发守卫（多节点下防止重复执行，且未抢到锁的节点不回写状态快照，避免覆盖真实失败状态）
            if (redisUtils != null && jobCode != null && !jobCode.isBlank()) {
                String jobGroup = (context.getJobDetail() != null && context.getJobDetail().getKey() != null)
                        ? context.getJobDetail().getKey().getGroup()
                        : "DEFAULT";
                String jobIdentity = jobGroup + ":" + jobCode;
                boolean manualTrigger = context.getTrigger() != null
                        && context.getTrigger().getKey() != null
                        && context.getTrigger().getKey().getName().startsWith("MT_");
                if (!manualTrigger) {
                    Date scheduled = context.getScheduledFireTime();
                    // 使用毫秒级计划触发时间戳作为去重槽位，避免亚秒级 FIXED_RATE 任务（100ms~999ms）被同秒合并丢弃
                    long fireSlotMs = (scheduled != null ? scheduled.getTime() : System.currentTimeMillis());
                    String dedupKey = FIRE_DEDUP_KEY_PREFIX + jobIdentity + ":" + fireSlotMs;
                    if (!redisUtils.setIfAbsent(dedupKey, jobTraceId, FIRE_DEDUP_TTL)) {
                        jobLog.debug("定时任务 [{}] 本触发窗({})已被其他节点认领，本节点跳过执行", jobIdentity, fireSlotMs);
                        return;
                    }
                }
                if (this instanceof NonConcurrentJob) {
                    runLockKey = RUN_LOCK_KEY_PREFIX + jobIdentity;
                    runLockOwner = jobTraceId;
                    if (!redisUtils.tryLock(runLockKey, runLockOwner, RUN_LOCK_TTL)) {
                        jobLog.info("定时任务 [{}] 仍有节点正在执行中（禁止并发重入），本节点已跳过", jobIdentity);
                        runLockKey = null;
                        return;
                    }
                }
            }

            shouldPublishSnapshot = true;
            if (springCtx == null || !springCtx.containsBean(handlerName)) {
                throw new IllegalStateException("未找到名为 [" + handlerName + "] 的 IScheduleTaskHandler Spring Bean");
            }
            Object bean = springCtx.getBean(handlerName);
            if (!(bean instanceof IScheduleTaskHandler taskHandler)) {
                throw new IllegalStateException("Bean [" + handlerName + "] 未实现 IScheduleTaskHandler 安全接口");
            }

            jobLog.info("开始执行定时任务 [code={}, handler={}, params={}]", jobCode, handlerName, jobParams);
            executeWithRetry(taskHandler, jobParams, Math.max(0, retryMax), jobCode);
            long costMs = (System.nanoTime() - startNano) / 1_000_000L;
            jobLog.info("定时任务执行成功 [code={}, 耗时={}ms]", jobCode, costMs);
        } catch (Throwable ex) {
            status = 0;
            shouldPublishSnapshot = true;
            if (ex instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            errorSummary = ex.getMessage() == null ? ex.getClass().getSimpleName() : ex.getMessage();
            if (errorSummary.length() > 450) {
                errorSummary = errorSummary.substring(0, 450) + "...";
            }
            long costMs = (System.nanoTime() - startNano) / 1_000_000L;
            jobLog.error("定时任务执行异常 [code={}, handler={}, 耗时={}ms]: {}",
                    jobCode, handlerName, costMs, ex.getMessage(), ex);
            if (ex instanceof Error err) {
                throw err;
            }
        } finally {
            if (redisUtils != null && runLockKey != null && runLockOwner != null) {
                try {
                    redisUtils.unlock(runLockKey, runLockOwner);
                } catch (Exception ignored) {
                }
            }
            executingThread.set(null);
            if (shouldPublishSnapshot && springCtx != null && jobId != null) {
                try {
                    long totalCostMs = (System.nanoTime() - startNano) / 1_000_000L;
                    ApplicationEventPublisher publisher = springCtx;
                    publisher.publishEvent(new JobExecutionSnapshotEvent(jobId, fireTime, status, totalCostMs, errorSummary));
                } catch (Exception ex) {
                    jobLog.warn("发布定时任务执行快照事件失败 [code={}]: {}", jobCode, ex.getMessage());
                }
            }
            MDC.remove(ApiResult.TRACE_ID_KEY);
        }
    }

    private void executeWithRetry(IScheduleTaskHandler handler, String params, int retryMax, String jobCode) throws Exception {
        int attempt = 0;
        while (true) {
            try {
                handler.execute(params);
                return;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw ex;
            } catch (Exception ex) {
                if (attempt >= retryMax) {
                    throw ex;
                }
                attempt++;
                jobLog.warn("定时任务 [{}] 执行失败，准备进行第 {}/{} 次重试: {}", jobCode, attempt, retryMax, ex.getMessage());
                try {
                    Thread.sleep(1000L);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw ie;
                }
            }
        }
    }
}
