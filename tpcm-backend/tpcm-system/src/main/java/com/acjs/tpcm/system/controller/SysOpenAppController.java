package com.acjs.tpcm.system.controller;

import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.framework.audit.AuditLog;
import com.acjs.tpcm.framework.web.annotation.RepeatSubmit;
import com.acjs.tpcm.system.domain.dto.OpenAppSaveDTO;
import com.acjs.tpcm.system.domain.vo.OpenApiScopeVO;
import com.acjs.tpcm.system.domain.vo.OpenAppCredentialResultVO;
import com.acjs.tpcm.system.domain.vo.OpenAppVO;
import com.acjs.tpcm.system.service.SysOpenAppService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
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
 * 第三方应用接入凭证（OpenAPI AppKey/AppSecret）后台管理控制器
 */
@RestController
@RequestMapping("/system/open-apps")
public class SysOpenAppController {

    private final SysOpenAppService openAppService;

    public SysOpenAppController(SysOpenAppService openAppService) {
        this.openAppService = openAppService;
    }

    @PreAuthorize("@perm.has('sys:openapp:view')")
    @GetMapping("/scopes")
    public ApiResult<List<OpenApiScopeVO>> listAvailableScopes() {
        return ApiResult.ok(openAppService.listAvailableScopes());
    }

    @PreAuthorize("@perm.has('sys:openapp:view')")
    @GetMapping("/list")
    public ApiResult<List<OpenAppVO>> listOpenApps(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "statusFlag", required = false) Integer statusFlag) {
        return ApiResult.ok(openAppService.listAllOpenApps(keyword, statusFlag));
    }

    @PreAuthorize("@perm.has('sys:openapp:create')")
    @RepeatSubmit
    @AuditLog(module = "第三方凭证", action = "CREATE")
    @PostMapping
    public ApiResult<OpenAppCredentialResultVO> createOpenApp(@Valid @RequestBody OpenAppSaveDTO dto) {
        return ApiResult.ok(openAppService.createOpenApp(dto));
    }

    @PreAuthorize("@perm.has('sys:openapp:update')")
    @RepeatSubmit
    @AuditLog(module = "第三方凭证", action = "UPDATE")
    @PutMapping
    public ApiResult<Void> updateOpenApp(@Valid @RequestBody OpenAppSaveDTO dto) {
        openAppService.updateOpenApp(dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:openapp:update')")
    @RepeatSubmit
    @AuditLog(module = "第三方凭证", action = "UPDATE")
    @PostMapping("/{id}/rotate-secret")
    public ApiResult<OpenAppCredentialResultVO> rotateSecret(@PathVariable("id") Long id) {
        return ApiResult.ok(openAppService.rotateAppSecret(id));
    }

    @PreAuthorize("@perm.has('sys:openapp:delete')")
    @AuditLog(module = "第三方凭证", action = "DELETE")
    @DeleteMapping("/{id}")
    public ApiResult<Void> deleteOpenApp(@PathVariable("id") Long id) {
        openAppService.deleteOpenApp(id);
        return ApiResult.ok();
    }
}
