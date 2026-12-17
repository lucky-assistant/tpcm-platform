package com.acjs.tpcm.framework.scheduler;

import com.acjs.tpcm.framework.cache.RedisUtils;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.quartz.JobDataMap;
import org.quartz.JobDetail;
import org.quartz.JobExecutionContext;
import org.quartz.JobKey;
import org.quartz.Trigger;
import org.quartz.TriggerKey;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationContext;

import java.time.Duration;
import java.util.Date;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * {@link QuartzJobExecutionWrapper} 单元测试（验证亚秒级毫秒去重槽位与 jobGroup 维度隔离）
 */
@ExtendWith(MockitoExtension.class)
class QuartzJobExecutionWrapperTest {

    @Mock
    private ApplicationContext applicationContext;
    @Mock
    private ObjectProvider<RedisUtils> redisProvider;
    @Mock
    private RedisUtils redisUtils;

    @AfterEach
    void tearDown() {
        new QuartzManageUtils(null).setApplicationContext(null);
    }

    @Test
    void shouldDistinguishSubSecondFiresAndSeparateJobGroups() {
        AtomicInteger execCount = new AtomicInteger(0);
        IScheduleTaskHandler handler = params -> execCount.incrementAndGet();

        when(applicationContext.getBeanProvider(RedisUtils.class)).thenReturn(redisProvider);
        when(redisProvider.getIfAvailable()).thenReturn(redisUtils);
        when(applicationContext.containsBean("demoHandler")).thenReturn(true);
        when(applicationContext.getBean("demoHandler")).thenReturn(handler);
        when(redisUtils.setIfAbsent(anyString(), any(), any(Duration.class))).thenReturn(true);
        when(redisUtils.tryLock(anyString(), anyString(), any(Duration.class))).thenReturn(true);

        new QuartzManageUtils(null).setApplicationContext(applicationContext);
        QuartzJobExecutionWrapper.NonConcurrentJob job = new QuartzJobExecutionWrapper.NonConcurrentJob();

        long baseSecMs = 1_760_000_000_000L;
        job.execute(mockContext("GROUP_A", "fast_job", new Date(baseSecMs + 100L)));
        job.execute(mockContext("GROUP_A", "fast_job", new Date(baseSecMs + 300L)));
        job.execute(mockContext("GROUP_B", "fast_job", new Date(baseSecMs + 100L)));

        assertEquals(3, execCount.get());
        verify(redisUtils).setIfAbsent(eq("tpcm:job:fire:GROUP_A:fast_job:" + (baseSecMs + 100L)), anyString(), any(Duration.class));
        verify(redisUtils).setIfAbsent(eq("tpcm:job:fire:GROUP_A:fast_job:" + (baseSecMs + 300L)), anyString(), any(Duration.class));
        verify(redisUtils).setIfAbsent(eq("tpcm:job:fire:GROUP_B:fast_job:" + (baseSecMs + 100L)), anyString(), any(Duration.class));
        verify(redisUtils, times(2)).tryLock(eq("tpcm:job:run:GROUP_A:fast_job"), anyString(), any(Duration.class));
        verify(redisUtils, times(1)).tryLock(eq("tpcm:job:run:GROUP_B:fast_job"), anyString(), any(Duration.class));
    }

    private JobExecutionContext mockContext(String group, String code, Date scheduledFireTime) {
        JobDataMap map = new JobDataMap();
        map.put(QuartzJobExecutionWrapper.DATA_JOB_ID, 1L);
        map.put(QuartzJobExecutionWrapper.DATA_JOB_CODE, code);
        map.put(QuartzJobExecutionWrapper.DATA_HANDLER_NAME, "demoHandler");

        JobDetail detail = mock(JobDetail.class);
        when(detail.getKey()).thenReturn(JobKey.jobKey(code, group));
        Trigger trigger = mock(Trigger.class);
        when(trigger.getKey()).thenReturn(TriggerKey.triggerKey(code, group));

        JobExecutionContext ctx = mock(JobExecutionContext.class);
        when(ctx.getMergedJobDataMap()).thenReturn(map);
        when(ctx.getJobDetail()).thenReturn(detail);
        when(ctx.getTrigger()).thenReturn(trigger);
        when(ctx.getScheduledFireTime()).thenReturn(scheduledFireTime);
        return ctx;
    }
}
