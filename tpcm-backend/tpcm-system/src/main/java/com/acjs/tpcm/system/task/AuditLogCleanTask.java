package com.acjs.tpcm.system.task;

import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.framework.scheduler.IScheduleTaskHandler;
import com.acjs.tpcm.system.service.SysAuditService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.LocalDateTime;

/**
 * 系统内置示例定时任务：定期自动清理超期历史操作审计与登录日志
 * <p>
 * 对应 {@code sys_schedule_job} 表中记录：{@code handler_name = 'auditLogCleanTask'}，
 * 动态参数示例：{@code {"retainDays": 90}}。多节点防重与禁止并发重入已由框架层 {@code QuartzJobExecutionWrapper} 统一托管。
 * </p>
 */
@Component("auditLogCleanTask")
public class AuditLogCleanTask implements IScheduleTaskHandler {

    private static final Logger jobLog = LoggerFactory.getLogger("JOB_LOGGER");

    private static final int MIN_RETAIN_DAYS = 7;
    private static final int MAX_RETAIN_DAYS = 3650;

    private final SysAuditService auditService;

    public AuditLogCleanTask(SysAuditService auditService) {
        this.auditService = auditService;
    }

    @Override
    public void validateParams(String jobParams) {
        if (jobParams == null || jobParams.isBlank()) {
            return;
        }
        JsonNode node = JsonUtils.readTree(jobParams);
        if (node == null || !node.isObject()) {
            throw new BizException("审计清理任务参数必须为 JSON 对象，例如 {\"retainDays\": 90}");
        }
        for (String key : node.propertyNames()) {
            if (!"retainDays".equals(key)) {
                throw new BizException("不支持的参数名 [" + key + "]，当前任务仅支持 retainDays（保留天数）");
            }
        }
        if (node.has("retainDays")) {
            JsonNode val = node.get("retainDays");
            if (val == null || !val.isIntegralNumber()) {
                throw new BizException("参数 retainDays 必须为整数，例如 {\"retainDays\": 90}");
            }
            int days = val.asInt();
            if (days < MIN_RETAIN_DAYS || days > MAX_RETAIN_DAYS) {
                throw new BizException("参数 retainDays 取值必须在 " + MIN_RETAIN_DAYS + " ~ " + MAX_RETAIN_DAYS + " 天之间");
            }
        }
    }

    @Override
    public void execute(String jobParams) {
        int retainDays = 90;
        if (jobParams != null && !jobParams.isBlank()) {
            JsonNode node = JsonUtils.readTree(jobParams);
            if (node != null && node.has("retainDays")) {
                retainDays = Math.max(7, node.get("retainDays").asInt(90));
            }
        }
        LocalDateTime cutoff = LocalDateTime.now().minusDays(retainDays);
        int deleted = auditService.cleanExpiredLogsBefore(cutoff);
        jobLog.info("[auditLogCleanTask] 已清理 {} 天前（早于 {}）的历史审计记录共 {} 条",
                retainDays, cutoff, deleted);
    }
}
