package com.acjs.tpcm.system.service;

import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.scheduler.QuartzManageUtils;
import com.acjs.tpcm.system.domain.dto.ScheduleJobUpdateDTO;
import com.acjs.tpcm.system.domain.entity.SysScheduleJob;
import com.acjs.tpcm.system.mapper.SysScheduleJobMapper;
import com.acjs.tpcm.system.task.AuditLogCleanTask;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * {@link SysScheduleJobService} 定时任务受控运维服务单元测试
 */
@ExtendWith(MockitoExtension.class)
class SysScheduleJobServiceTest {

    @Mock
    private SysScheduleJobMapper scheduleJobMapper;
    @Mock
    private QuartzManageUtils quartzManageUtils;
    @Mock
    private ScheduleJobBootstrapService bootstrapService;
    @Mock
    private RedisUtils redisUtils;

    private SysScheduleJobService jobService;

    @BeforeEach
    void setUp() {
        jobService = new SysScheduleJobService(scheduleJobMapper, quartzManageUtils, bootstrapService, redisUtils);
    }

    private SysScheduleJob sampleCronJob(int status) {
        SysScheduleJob job = new SysScheduleJob();
        job.setId(90001L);
        job.setJobCode("audit_log_clean_job");
        job.setJobName("历史审计日志清理");
        job.setJobGroup("SYSTEM");
        job.setHandlerName("auditLogCleanTask");
        job.setTriggerType("CRON");
        job.setCronExpression("0 30 2 * * ?");
        job.setJobStatus(status);
        return job;
    }

    @Test
    void shouldRejectInvalidCronAndInvalidJsonParamsOnUpdate() {
        when(scheduleJobMapper.selectById(90001L)).thenReturn(sampleCronJob(1));

        ScheduleJobUpdateDTO badCron = new ScheduleJobUpdateDTO();
        badCron.setJobName("清理任务");
        badCron.setCronExpression("invalid-cron");
        assertThrows(BizException.class, () -> jobService.updateJobConfig(90001L, badCron));

        ScheduleJobUpdateDTO badJson = new ScheduleJobUpdateDTO();
        badJson.setJobName("清理任务");
        badJson.setCronExpression("0 0 3 * * ?");
        badJson.setJobParams("{broken json");
        BizException ex = assertThrows(BizException.class, () -> jobService.updateJobConfig(90001L, badJson));
        assertTrue(ex.getMessage().contains("JSON"));
        verify(scheduleJobMapper, never()).updateById(any(SysScheduleJob.class));
    }

    @Test
    void shouldUpdateConfigAndBroadcastClusterSync() {
        SysScheduleJob existing = sampleCronJob(1);
        when(scheduleJobMapper.selectById(90001L)).thenReturn(existing);

        ScheduleJobUpdateDTO dto = new ScheduleJobUpdateDTO();
        dto.setJobName("清理审计日志-改");
        dto.setCronExpression("0 0 4 * * ?");
        dto.setJobParams("{\"retainDays\":60}");
        dto.setConcurrentFlag(0);
        dto.setMisfirePolicy(1);
        dto.setRetryMaxCount(2);

        jobService.updateJobConfig(90001L, dto);

        assertEquals("auditLogCleanTask", existing.getHandlerName());
        assertEquals("0 0 4 * * ?", existing.getCronExpression());
        verify(scheduleJobMapper).updateById(existing);
        verify(bootstrapService).reloadAllJobsFromDatabase();
        verify(redisUtils).publish(eq(SysScheduleJobService.JOB_SYNC_CHANNEL), anyString());
    }

    @Test
    void shouldBlockTriggerOnceWhenJobIsStopped() {
        when(scheduleJobMapper.selectById(90001L)).thenReturn(sampleCronJob(0));
        BizException ex = assertThrows(BizException.class, () -> jobService.triggerJobOnce(90001L));
        assertTrue(ex.getMessage().contains("停用"));
        verify(quartzManageUtils, never()).triggerOnce(anyString(), anyString());
    }

    @Test
    void shouldPreviewNextFiveCronExecutionTimes() {
        List<String> times = jobService.previewCronNextTimes("0 0 2 * * ?", 5);
        assertEquals(5, times.size());
        assertThrows(BizException.class, () -> jobService.previewCronNextTimes("bad", 5));
    }

    @Test
    void shouldRejectInvalidBusinessJobParamsViaHandlerValidation() {
        SysScheduleJobService serviceWithHandler = new SysScheduleJobService(
                scheduleJobMapper,
                quartzManageUtils,
                bootstrapService,
                redisUtils,
                java.util.Map.of("auditLogCleanTask", new AuditLogCleanTask(mock(SysAuditService.class))));
        when(scheduleJobMapper.selectById(90001L)).thenReturn(sampleCronJob(1));

        ScheduleJobUpdateDTO typoDto = new ScheduleJobUpdateDTO();
        typoDto.setJobName("审计清理");
        typoDto.setCronExpression("0 30 2 * * ?");
        typoDto.setJobParams("{\"retainDay\": 180}");
        BizException typoEx = assertThrows(BizException.class, () -> serviceWithHandler.updateJobConfig(90001L, typoDto));
        assertTrue(typoEx.getMessage().contains("retainDay"));

        ScheduleJobUpdateDTO rangeDto = new ScheduleJobUpdateDTO();
        rangeDto.setJobName("审计清理");
        rangeDto.setCronExpression("0 30 2 * * ?");
        rangeDto.setJobParams("{\"retainDays\": 3}");
        BizException rangeEx = assertThrows(BizException.class, () -> serviceWithHandler.updateJobConfig(90001L, rangeDto));
        assertTrue(rangeEx.getMessage().contains("7 ~ 3650"));

        ScheduleJobUpdateDTO validDto = new ScheduleJobUpdateDTO();
        validDto.setJobName("审计清理");
        validDto.setCronExpression("0 30 2 * * ?");
        validDto.setJobParams("{\"retainDays\": 180}");
        assertDoesNotThrow(() -> serviceWithHandler.updateJobConfig(90001L, validDto));
    }
}
