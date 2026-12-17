package com.acjs.tpcm.system.controller;

import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.framework.audit.AuditLog;
import com.acjs.tpcm.framework.web.annotation.RepeatSubmit;
import com.acjs.tpcm.system.domain.dto.ConfigParamSaveDTO;
import com.acjs.tpcm.system.domain.dto.SecurityPolicyDTO;
import com.acjs.tpcm.system.domain.entity.SysConfig;
import com.acjs.tpcm.system.service.SysConfigService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 系统安全策略与动态参数配置控制器
 */
@RestController
@RequestMapping("/system/configs")
public class SysConfigController {

    private final SysConfigService configService;

    public SysConfigController(SysConfigService configService) {
        this.configService = configService;
    }

    @PreAuthorize("@perm.has('sys:config:view')")
    @GetMapping("/security-policy")
    public ApiResult<SecurityPolicyDTO> getSecurityPolicy() {
        return ApiResult.ok(configService.getSecurityPolicy());
    }

    @PreAuthorize("@perm.has('sys:config:update')")
    @AuditLog(module = "安全与参数", action = "UPDATE")
    @PutMapping("/security-policy")
    public ApiResult<Void> updateSecurityPolicy(@Valid @RequestBody SecurityPolicyDTO policy) {
        configService.updateSecurityPolicy(policy);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:config:view')")
    @GetMapping("/list")
    public ApiResult<List<SysConfig>> listAllParams() {
        return ApiResult.ok(configService.listAllParams());
    }

    @PreAuthorize("@perm.has('sys:config:update')")
    @RepeatSubmit
    @AuditLog(module = "安全与参数", action = "CREATE")
    @PostMapping
    public ApiResult<Void> createCustomParam(@Valid @RequestBody ConfigParamSaveDTO dto) {
        dto.setId(null);
        configService.saveCustomParam(dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:config:update')")
    @RepeatSubmit
    @AuditLog(module = "安全与参数", action = "UPDATE")
    @PutMapping
    public ApiResult<Void> updateCustomParam(@Valid @RequestBody ConfigParamSaveDTO dto) {
        if (dto.getId() == null) {
            throw new BizException("修改自定义参数必须传入目标ID");
        }
        configService.saveCustomParam(dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:config:update')")
    @AuditLog(module = "安全与参数", action = "DELETE")
    @DeleteMapping("/{id}")
    public ApiResult<Void> deleteCustomParam(@PathVariable("id") Long id) {
        configService.deleteCustomParam(id);
        return ApiResult.ok();
    }
}
