package com.acjs.tpcm.system.controller;

import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.framework.audit.AuditLog;
import com.acjs.tpcm.framework.web.annotation.RepeatSubmit;
import com.acjs.tpcm.system.domain.entity.SysUpgradeRecord;
import com.acjs.tpcm.system.domain.vo.UpgradeOverviewVO;
import com.acjs.tpcm.system.service.SysUpgradeService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 系统版本升级管理控制器（上传校验、执行升级、单次回退上一版与日志查询）
 */
@RestController
@RequestMapping("/system/upgrades")
public class SysUpgradeController {

    private final SysUpgradeService upgradeService;

    public SysUpgradeController(SysUpgradeService upgradeService) {
        this.upgradeService = upgradeService;
    }

    @PreAuthorize("@perm.has('sys:upgrade:view')")
    @GetMapping("/overview")
    public ApiResult<UpgradeOverviewVO> overview(
            @RequestParam(value = "versionNo", required = false) String versionNo,
            @RequestParam(value = "upgradeStatus", required = false) String upgradeStatus) {
        return ApiResult.ok(upgradeService.getOverview(versionNo, upgradeStatus));
    }

    @PreAuthorize("@perm.has('sys:upgrade:upload')")
    @AuditLog(module = "系统升级", action = "CREATE")
    @PostMapping("/upload")
    public ApiResult<SysUpgradeRecord> upload(@RequestParam("file") MultipartFile file) {
        return ApiResult.ok(upgradeService.uploadPackage(file));
    }

    @PreAuthorize("@perm.has('sys:upgrade:exec')")
    @RepeatSubmit
    @AuditLog(module = "系统升级", action = "UPDATE")
    @PostMapping("/{id}/execute")
    public ApiResult<Void> execute(@PathVariable("id") Long id) {
        upgradeService.executeUpgrade(id);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:upgrade:rollback')")
    @RepeatSubmit
    @AuditLog(module = "系统升级", action = "UPDATE")
    @PostMapping("/{id}/rollback")
    public ApiResult<Void> rollback(@PathVariable("id") Long id) {
        upgradeService.rollbackUpgrade(id);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:upgrade:view')")
    @GetMapping("/{id}/log")
    public ApiResult<String> getLog(@PathVariable("id") Long id) {
        return ApiResult.ok(upgradeService.getUpgradeLog(id));
    }

    @PreAuthorize("@perm.has('sys:upgrade:upload')")
    @AuditLog(module = "系统升级", action = "DELETE")
    @DeleteMapping("/{id}")
    public ApiResult<Void> delete(@PathVariable("id") Long id) {
        upgradeService.deleteRecord(id);
        return ApiResult.ok();
    }
}
