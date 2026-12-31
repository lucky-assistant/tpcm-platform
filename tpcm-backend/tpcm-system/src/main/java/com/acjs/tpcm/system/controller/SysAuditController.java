package com.acjs.tpcm.system.controller;

import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.common.model.PageResult;
import com.acjs.tpcm.framework.audit.AuditLog;
import com.acjs.tpcm.framework.web.annotation.RateLimit;
import com.acjs.tpcm.system.domain.dto.LoginAuditQueryDTO;
import com.acjs.tpcm.system.domain.dto.OperAuditQueryDTO;
import com.acjs.tpcm.system.domain.entity.SysLoginAudit;
import com.acjs.tpcm.system.domain.entity.SysOperAudit;
import com.acjs.tpcm.system.service.SysAuditService;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Map;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 操作审计日志、安全登录审计检索与导出控制器
 * <p>
 * GET 查询中的 {@code LocalDateTime} 参数已由全局 {@link com.acjs.tpcm.framework.config.WebMvcConfig} 统一解析，
 * 无需在控制器中手写 {@code @InitBinder}。
 * </p>
 */
@RestController
@RequestMapping("/audit")
public class SysAuditController {

    private final SysAuditService auditService;

    public SysAuditController(SysAuditService auditService) {
        this.auditService = auditService;
    }

    @PreAuthorize("@perm.has('sys:audit:view')")
    @GetMapping("/oper/page")
    public ApiResult<PageResult<SysOperAudit>> pageOperAudits(OperAuditQueryDTO query) {
        return ApiResult.ok(auditService.pageOperAudits(query));
    }

    @PreAuthorize("@perm.has('sys:audit:export')")
    @GetMapping("/oper/export/check")
    public ApiResult<Map<String, Object>> checkOperExport(OperAuditQueryDTO query) {
        return ApiResult.ok(auditService.checkOperExport(query));
    }

    @PreAuthorize("@perm.has('sys:audit:export')")
    @RateLimit(limitType = RateLimit.LimitType.USER, maxRequests = 10, windowSeconds = 60)
    @AuditLog(module = "审计日志", action = "EXPORT")
    @GetMapping("/oper/export")
    public void exportOperAudits(OperAuditQueryDTO query, HttpServletResponse response) {
        auditService.exportOperAudits(query, response);
    }

    @PreAuthorize("@perm.has('sys:audit:view')")
    @GetMapping("/login/page")
    public ApiResult<PageResult<SysLoginAudit>> pageLoginAudits(LoginAuditQueryDTO query) {
        return ApiResult.ok(auditService.pageLoginAudits(query));
    }
}
