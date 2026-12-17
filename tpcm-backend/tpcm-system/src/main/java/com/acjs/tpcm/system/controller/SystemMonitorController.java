package com.acjs.tpcm.system.controller;

import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.common.utils.SystemResourceUtils;
import com.acjs.tpcm.framework.orm.DbPoolMonitorService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.Map;

/**
 * 系统运行态资源与数据库连接池监控控制器
 */
@RestController
@RequestMapping("/monitor")
public class SystemMonitorController {

    private final DbPoolMonitorService dbPoolMonitorService;

    public SystemMonitorController(DbPoolMonitorService dbPoolMonitorService) {
        this.dbPoolMonitorService = dbPoolMonitorService;
    }

    @PreAuthorize("@perm.has('sys:monitor:view')")
    @GetMapping("/db-pool")
    public ApiResult<Map<String, Object>> getDbPoolMetrics() {
        return ApiResult.ok(dbPoolMonitorService.collectMetrics());
    }

    @PreAuthorize("@perm.has('sys:monitor:view')")
    @GetMapping("/server")
    public ApiResult<SystemResourceUtils.ServerResourceSnapshot> getServerMetrics() {
        return ApiResult.ok(SystemResourceUtils.sampleSnapshot(Duration.ofMillis(250)));
    }
}
