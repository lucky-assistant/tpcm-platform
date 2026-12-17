package com.acjs.tpcm.framework.scheduler;

/**
 * 通用安全定时任务处理器标准接口（杜绝任意类反射导致的远程代码执行 RCE 漏洞）
 * <p>
 * 如何在新业务模块新增一个定时任务（仅需两步）：
 * 1. 编写一个 Spring {@code @Component("yourBeanName")} 类实现本接口；
 * 2. 在数据库 {@code sys_schedule_job} 表中配置 {@code handler_name = 'yourBeanName'} 及触发表达式，
 *    项目启动时将自动扫描纳管并按策略调度运行！
 * </p>
 */
public interface IScheduleTaskHandler {

    /**
     * 校验后台保存的 JSON 动态参数是否符合当前任务的业务约束（可选覆写）
     * <p>
     * 仅在管理员修改定时任务配置并保存时调用，若参数键名拼错、类型不符或数值越界，
     * 可直接抛出业务异常（如 {@code BizException} / {@code IllegalArgumentException}）驳回保存，
     * 避免参数静默回退默认值引发线上误删或调度偏差。
     * </p>
     *
     * @param jobParams 已经过 JSON 语法校验的动态参数文本（可能为 {@code null}）
     */
    default void validateParams(String jobParams) {
        // 默认不限制，有动态参数要求的任务按需覆写
    }

    /**
     * 执行定时任务业务逻辑
     *
     * @param jobParams 数据库 {@code sys_schedule_job.job_params} 中配置的 JSON 动态参数（可为空）
     * @throws Exception 任务执行异常（由框架统一捕获记录耗时、按配置重试并通过 {@code JOB_LOGGER} 输出日志）
     */
    void execute(String jobParams) throws Exception;
}
