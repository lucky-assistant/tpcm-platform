package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.DateTimeUtils;
import com.acjs.tpcm.common.utils.IdUtils;
import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.common.utils.StringUtils;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.orm.TransactionUtils;
import com.acjs.tpcm.framework.scheduler.CronUtils;
import com.acjs.tpcm.framework.scheduler.IScheduleTaskHandler;
import com.acjs.tpcm.framework.scheduler.QuartzManageUtils;
import com.acjs.tpcm.system.domain.dto.ScheduleJobUpdateDTO;
import com.acjs.tpcm.system.domain.entity.SysScheduleJob;
import com.acjs.tpcm.system.domain.vo.ScheduleJobVO;
import com.acjs.tpcm.system.mapper.SysScheduleJobMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 定时任务受控运维服务（查看快照、启停、调周期/参数、手动触发与 Redis 集群广播同步）
 * <p>
 * 安全红线：仅管理数据库中预先登记的固定任务，禁止新增/删除任务或修改 {@code handlerName}，
 * 物理杜绝反射 RCE 风险；变更落库后先刷新本机 Quartz 内存调度器，再通过 {@value #JOB_SYNC_CHANNEL}
 * 通知集群其余节点同步重载。
 * </p>
 */
@Service
public class SysScheduleJobService {

    private static final Logger log = LoggerFactory.getLogger(SysScheduleJobService.class);

    /** Redis Pub/Sub 集群定时任务配置同步广播频道 */
    public static final String JOB_SYNC_CHANNEL = "tpcm:topic:job-sync";

    /** 本节点唯一标识，用于收到自身广播时跳过重复重载 */
    public static final String CURRENT_NODE_ID = "node-" + IdUtils.simpleUuid().substring(0, 12);

    private final SysScheduleJobMapper scheduleJobMapper;
    private final QuartzManageUtils quartzManageUtils;
    private final ScheduleJobBootstrapService bootstrapService;
    private final RedisUtils redisUtils;
    private final Map<String, IScheduleTaskHandler> taskHandlers;

    public SysScheduleJobService(
            SysScheduleJobMapper scheduleJobMapper,
            QuartzManageUtils quartzManageUtils,
            ScheduleJobBootstrapService bootstrapService,
            RedisUtils redisUtils) {
        this(scheduleJobMapper, quartzManageUtils, bootstrapService, redisUtils, Collections.emptyMap());
    }

    @Autowired
    public SysScheduleJobService(
            SysScheduleJobMapper scheduleJobMapper,
            QuartzManageUtils quartzManageUtils,
            ScheduleJobBootstrapService bootstrapService,
            RedisUtils redisUtils,
            Map<String, IScheduleTaskHandler> taskHandlers) {
        this.scheduleJobMapper = scheduleJobMapper;
        this.quartzManageUtils = quartzManageUtils;
        this.bootstrapService = bootstrapService;
        this.redisUtils = redisUtils;
        this.taskHandlers = taskHandlers == null ? Collections.emptyMap() : taskHandlers;
    }

    /**
     * 查询所有已纳管定时任务（合并 Quartz 实时触发器状态与预计下次触发时间）
     */
    public List<ScheduleJobVO> listJobs(String keyword, Integer jobStatus) {
        LambdaQueryWrapper<SysScheduleJob> wrapper = new LambdaQueryWrapper<SysScheduleJob>()
                .eq(jobStatus != null, SysScheduleJob::getJobStatus, jobStatus)
                .and(StringUtils.isNotBlank(keyword), w -> w
                        .like(SysScheduleJob::getJobCode, keyword.trim())
                        .or().like(SysScheduleJob::getJobName, keyword.trim())
                        .or().like(SysScheduleJob::getHandlerName, keyword.trim()))
                .orderByAsc(SysScheduleJob::getId);
        List<SysScheduleJob> jobs = scheduleJobMapper.selectList(wrapper);

        Map<String, QuartzManageUtils.JobRuntimeInfo> runtimeMap = new HashMap<>();
        try {
            for (QuartzManageUtils.JobRuntimeInfo info : quartzManageUtils.listAllJobs()) {
                runtimeMap.put(buildRuntimeKey(info.jobGroup(), info.jobCode()), info);
            }
        } catch (Exception e) {
            log.warn("读取 Quartz 运行态快照异常，降级仅展示数据库记录: {}", e.getMessage());
        }

        return jobs.stream().map(job -> toVO(job, runtimeMap)).toList();
    }

    /**
     * 修改既有定时任务的调度周期、动态参数与重试/并发策略（禁止修改 handlerName/jobCode/jobGroup）
     */
    @Transactional(rollbackFor = Exception.class)
    public void updateJobConfig(Long id, ScheduleJobUpdateDTO dto) {
        SysScheduleJob job = requireJob(id);
        String triggerType = StringUtils.isBlank(job.getTriggerType())
                ? "CRON" : job.getTriggerType().trim().toUpperCase();

        if ("CRON".equals(triggerType)) {
            if (StringUtils.isBlank(dto.getCronExpression()) || !CronUtils.isValid(dto.getCronExpression())) {
                throw new BizException("Cron 表达式非法: " + CronUtils.getInvalidMessage(dto.getCronExpression()));
            }
            job.setCronExpression(dto.getCronExpression().trim());
        } else if ("FIXED_RATE".equals(triggerType)) {
            if (dto.getIntervalMillis() == null || dto.getIntervalMillis() < 1000L) {
                throw new BizException("固定频率任务的间隔周期不能小于 1000 毫秒");
            }
            job.setIntervalMillis(dto.getIntervalMillis());
        } else {
            throw new BizException("当前任务触发类型不支持在线修改: " + triggerType);
        }

        String trimmedParams = StringUtils.trimToNull(dto.getJobParams());
        if (trimmedParams != null && !JsonUtils.isValidJson(trimmedParams)) {
            throw new BizException("任务动态参数必须为合法的 JSON 格式");
        }
        IScheduleTaskHandler handler = taskHandlers.get(job.getHandlerName());
        if (handler != null) {
            handler.validateParams(trimmedParams);
        }

        job.setJobName(dto.getJobName().trim());
        job.setJobParams(trimmedParams);
        if (dto.getConcurrentFlag() != null) {
            job.setConcurrentFlag(dto.getConcurrentFlag());
        }
        if (dto.getMisfirePolicy() != null) {
            job.setMisfirePolicy(dto.getMisfirePolicy());
        }
        if (dto.getRetryMaxCount() != null) {
            job.setRetryMaxCount(dto.getRetryMaxCount());
        }
        job.setRemarkText(StringUtils.trimToNull(dto.getRemarkText()));
        scheduleJobMapper.updateById(job);

        syncClusterAfterCommit("update:" + job.getJobCode());
    }

    /**
     * 切换定时任务启停状态（1-启用 0-停用）
     */
    @Transactional(rollbackFor = Exception.class)
    public void changeJobStatus(Long id, Integer jobStatus) {
        if (!Integer.valueOf(0).equals(jobStatus) && !Integer.valueOf(1).equals(jobStatus)) {
            throw new BizException("任务状态仅支持 0（停用）或 1（启用）");
        }
        SysScheduleJob job = requireJob(id);
        if (jobStatus.equals(job.getJobStatus())) {
            return;
        }
        job.setJobStatus(jobStatus);
        scheduleJobMapper.updateById(job);

        syncClusterAfterCommit("status:" + job.getJobCode() + "=" + jobStatus);
    }

    /**
     * 手动立即触发执行一次（仅对已启用任务开放，统一经由 QuartzJobExecutionWrapper 记录日志与快照）
     */
    public void triggerJobOnce(Long id) {
        SysScheduleJob job = requireJob(id);
        if (!Integer.valueOf(1).equals(job.getJobStatus())) {
            throw new BizException("当前任务处于停用状态，请先启用后再手动触发执行");
        }
        String group = safeGroup(job.getJobGroup());
        if (!quartzManageUtils.exists(job.getJobCode(), group)) {
            bootstrapService.reloadAllJobsFromDatabase();
        }
        if (!quartzManageUtils.exists(job.getJobCode(), group)) {
            throw new BizException("调度器中未找到该任务，请先检查任务配置后重试");
        }
        quartzManageUtils.triggerOnce(job.getJobCode(), group);
    }

    /**
     * 手动触发全集群从数据库重新装配所有定时任务（适合 DBA 直改表后热重载）
     */
    public void reloadAllJobs() {
        syncClusterNow("manual-reload");
    }

    /**
     * 预览指定 Cron 表达式未来 N 次执行时间（防误配高频表达式）
     */
    public List<String> previewCronNextTimes(String cronExpression, int count) {
        if (StringUtils.isBlank(cronExpression) || !CronUtils.isValid(cronExpression)) {
            throw new BizException("Cron 表达式非法: " + CronUtils.getInvalidMessage(cronExpression));
        }
        int safeCount = Math.max(1, Math.min(count, 10));
        List<LocalDateTime> times = CronUtils.getNextExecutionTimes(cronExpression.trim(), safeCount);
        return times.stream().map(DateTimeUtils::format).toList();
    }

    private SysScheduleJob requireJob(Long id) {
        SysScheduleJob job = scheduleJobMapper.selectById(id);
        if (job == null) {
            throw new BizException("定时任务不存在");
        }
        return job;
    }

    private void syncClusterAfterCommit(String reason) {
        TransactionUtils.afterCommit(() -> syncClusterNow(reason));
    }

    private void syncClusterNow(String reason) {
        bootstrapService.reloadAllJobsFromDatabase();
        try {
            redisUtils.publish(JOB_SYNC_CHANNEL, CURRENT_NODE_ID + "|" + reason);
        } catch (Exception e) {
            log.warn("发布定时任务集群同步广播失败（本机已生效）: {}", e.getMessage());
        }
    }

    private ScheduleJobVO toVO(SysScheduleJob job, Map<String, QuartzManageUtils.JobRuntimeInfo> runtimeMap) {
        ScheduleJobVO vo = new ScheduleJobVO();
        vo.setId(job.getId());
        vo.setJobCode(job.getJobCode());
        vo.setJobName(job.getJobName());
        vo.setJobGroup(safeGroup(job.getJobGroup()));
        vo.setHandlerName(job.getHandlerName());
        vo.setJobParams(job.getJobParams());
        vo.setTriggerType(job.getTriggerType());
        vo.setCronExpression(job.getCronExpression());
        vo.setIntervalMillis(job.getIntervalMillis());
        vo.setConcurrentFlag(job.getConcurrentFlag());
        vo.setMisfirePolicy(job.getMisfirePolicy());
        vo.setRetryMaxCount(job.getRetryMaxCount());
        vo.setJobStatus(job.getJobStatus());
        vo.setLastRunTime(job.getLastRunTime());
        vo.setLastExecStatus(job.getLastExecStatus());
        vo.setLastCostMillis(job.getLastCostMillis());
        vo.setLastErrorMsg(job.getLastErrorMsg());
        vo.setRemarkText(job.getRemarkText());
        vo.setUpdateTime(job.getUpdateTime());

        QuartzManageUtils.JobRuntimeInfo runtime = runtimeMap.get(buildRuntimeKey(job.getJobGroup(), job.getJobCode()));
        if (runtime != null) {
            vo.setRuntimeState(runtime.triggerState());
            vo.setNextFireTime(runtime.nextFireTime());
        } else {
            vo.setRuntimeState(Integer.valueOf(1).equals(job.getJobStatus()) ? "UNLOADED" : "STOPPED");
        }
        return vo;
    }

    private String safeGroup(String group) {
        return StringUtils.isBlank(group) ? "DEFAULT" : group.trim();
    }

    private String buildRuntimeKey(String group, String code) {
        return safeGroup(group) + ":" + code;
    }
}
