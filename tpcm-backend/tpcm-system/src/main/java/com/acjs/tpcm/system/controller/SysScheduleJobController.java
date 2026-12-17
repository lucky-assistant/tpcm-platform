package com.acjs.tpcm.system.controller;

import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.framework.audit.AuditLog;
import com.acjs.tpcm.framework.web.annotation.RepeatSubmit;
import com.acjs.tpcm.system.domain.dto.ScheduleJobUpdateDTO;
import com.acjs.tpcm.system.domain.vo.ScheduleJobVO;
import com.acjs.tpcm.system.service.SysScheduleJobService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 定时任务受控运维控制器
 * <p>
 * 刻意不提供新增/删除/篡改 handlerName 接口，仅开放只读监控快照、Cron 预览、受控编辑、启停、手动执行与全集群重载。
 * </p>
 */
@RestController
@RequestMapping("/system/jobs")
public class SysScheduleJobController {

    private final SysScheduleJobService scheduleJobService;

    public SysScheduleJobController(SysScheduleJobService scheduleJobService) {
        this.scheduleJobService = scheduleJobService;
    }

    @PreAuthorize("@perm.has('sys:job:view')")
    @GetMapping
    public ApiResult<List<ScheduleJobVO>> listJobs(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "jobStatus", required = false) Integer jobStatus) {
        return ApiResult.ok(scheduleJobService.listJobs(keyword, jobStatus));
    }

    @PreAuthorize("@perm.has('sys:job:view')")
    @GetMapping("/cron-preview")
    public ApiResult<List<String>> previewCron(
            @RequestParam("cron") String cron,
            @RequestParam(value = "count", defaultValue = "5") int count) {
        return ApiResult.ok(scheduleJobService.previewCronNextTimes(cron, count));
    }

    @PreAuthorize("@perm.has('sys:job:update')")
    @RepeatSubmit
    @AuditLog(module = "定时任务", action = "UPDATE")
    @PutMapping("/{id}")
    public ApiResult<Void> updateJob(
            @PathVariable("id") Long id,
            @Valid @RequestBody ScheduleJobUpdateDTO dto) {
        scheduleJobService.updateJobConfig(id, dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:job:update')")
    @RepeatSubmit
    @AuditLog(module = "定时任务", action = "UPDATE")
    @PutMapping("/{id}/status")
    public ApiResult<Void> changeStatus(
            @PathVariable("id") Long id,
            @RequestParam("jobStatus") Integer jobStatus) {
        scheduleJobService.changeJobStatus(id, jobStatus);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:job:run')")
    @RepeatSubmit
    @AuditLog(module = "定时任务", action = "UPDATE")
    @PostMapping("/{id}/run-once")
    public ApiResult<Void> runOnce(@PathVariable("id") Long id) {
        scheduleJobService.triggerJobOnce(id);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:job:update')")
    @RepeatSubmit
    @AuditLog(module = "定时任务", action = "UPDATE")
    @PostMapping("/reload")
    public ApiResult<Void> reloadAllJobs() {
        scheduleJobService.reloadAllJobs();
        return ApiResult.ok();
    }
}
