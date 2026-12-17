package com.acjs.tpcm.framework.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.aop.interceptor.AsyncUncaughtExceptionHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.TaskDecorator;
import org.springframework.scheduling.annotation.AsyncConfigurer;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;

/**
 * 全局自定义有界异步线程池配置（接管全项目所有 {@code @Async} 注解方法）
 * <p>
 * 设计原因：
 * 1. 遵循《阿里巴巴Java开发手册》强制规范，替换 Spring 默认的 Integer.MAX_VALUE 无界队列线程池，防止高并发或数据库卡慢时堆内存溢出（OOM）；
 * 2. 挂载 {@link MdcTaskDecorator} 复制当前线程的 MDC 上下文，确保异步审计日志与异步事件继承主请求的 {@code traceId}，任务结束后恢复/清空 MDC 防止线程复用串号。
 * </p>
 */
@EnableAsync
@Configuration
public class ThreadPoolConfig implements AsyncConfigurer {

    private static final Logger log = LoggerFactory.getLogger(ThreadPoolConfig.class);

    public static final String ASYNC_EXECUTOR_BEAN = "tpcmAsyncExecutor";

    @Bean(name = ASYNC_EXECUTOR_BEAN)
    public ThreadPoolTaskExecutor tpcmAsyncExecutor() {
        int cpuCores = Math.max(2, Runtime.getRuntime().availableProcessors());
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(cpuCores);
        executor.setMaxPoolSize(cpuCores * 2);
        // 严格有界队列，防止内存堆积
        executor.setQueueCapacity(1000);
        executor.setKeepAliveSeconds(60);
        executor.setThreadNamePrefix("tpcm-async-");
        // 队列满时退回调用者线程执行，确保审计数据不丢失且自动起到背压限速作用
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.CallerRunsPolicy());
        // 挂载 MDC traceId 上下文传递装饰器
        executor.setTaskDecorator(new MdcTaskDecorator());
        // 优雅停机：等待正在执行的异步审计落库任务完成后再销毁线程池
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(15);
        executor.initialize();
        return executor;
    }

    @Override
    public Executor getAsyncExecutor() {
        return tpcmAsyncExecutor();
    }

    @Override
    public AsyncUncaughtExceptionHandler getAsyncUncaughtExceptionHandler() {
        return (ex, method, params) ->
                log.error("异步任务执行未捕获异常 [method={}.{}]: {}",
                        method.getDeclaringClass().getSimpleName(), method.getName(), ex.getMessage(), ex);
    }

    /**
     * 跨线程 SLF4J MDC（traceId）无污染传递装饰器
     * <p>
     * 兼容 {@link ThreadPoolExecutor.CallerRunsPolicy}：执行前备份当前执行线程原有 MDC，
     * 执行完毕后精确恢复原有 MDC（而非粗暴清空），防止触发背压在 HTTP 线程同步执行时擦除主请求 traceId。
     * </p>
     */
    public static class MdcTaskDecorator implements TaskDecorator {
        @Override
        public Runnable decorate(Runnable runnable) {
            Map<String, String> parentContextMap = MDC.getCopyOfContextMap();
            return () -> {
                Map<String, String> previousContextMap = MDC.getCopyOfContextMap();
                try {
                    if (parentContextMap != null) {
                        MDC.setContextMap(parentContextMap);
                    } else {
                        MDC.clear();
                    }
                    runnable.run();
                } finally {
                    if (previousContextMap != null) {
                        MDC.setContextMap(previousContextMap);
                    } else {
                        MDC.clear();
                    }
                }
            };
        }
    }
}
