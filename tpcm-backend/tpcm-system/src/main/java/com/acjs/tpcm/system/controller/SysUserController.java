package com.acjs.tpcm.system.controller;

import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.common.model.PageResult;
import com.acjs.tpcm.framework.audit.AuditLog;
import com.acjs.tpcm.framework.excel.ExcelUtils;
import com.acjs.tpcm.framework.web.annotation.RateLimit;
import com.acjs.tpcm.framework.web.annotation.RepeatSubmit;
import com.acjs.tpcm.system.domain.dto.UserQueryDTO;
import com.acjs.tpcm.system.domain.dto.UserResetPwdDTO;
import com.acjs.tpcm.system.domain.dto.UserSaveDTO;
import com.acjs.tpcm.system.domain.vo.UserExportExcelVO;
import com.acjs.tpcm.system.domain.vo.UserVO;
import com.acjs.tpcm.system.service.SysUserService;
import jakarta.servlet.http.HttpServletResponse;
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

/**
 * 系统用户管理、账号解锁、强制下线与报表导出控制器
 */
@RestController
@RequestMapping("/system/users")
public class SysUserController {

    private final SysUserService userService;

    public SysUserController(SysUserService userService) {
        this.userService = userService;
    }

    @PreAuthorize("@perm.has('sys:user:view')")
    @GetMapping("/page")
    public ApiResult<PageResult<UserVO>> pageUsers(UserQueryDTO query) {
        return ApiResult.ok(userService.pageUsers(query));
    }

    @PreAuthorize("@perm.has('sys:user:create')")
    @RepeatSubmit
    @AuditLog(module = "用户管理", action = "CREATE")
    @PostMapping
    public ApiResult<Void> createUser(@Valid @RequestBody UserSaveDTO dto) {
        dto.setId(null);
        userService.saveUser(dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:user:update')")
    @RepeatSubmit
    @AuditLog(module = "用户管理", action = "UPDATE")
    @PutMapping
    public ApiResult<Void> updateUser(@Valid @RequestBody UserSaveDTO dto) {
        if (dto.getId() == null) {
            throw new BizException("修改用户必须传入目标用户ID");
        }
        userService.saveUser(dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:user:delete')")
    @AuditLog(module = "用户管理", action = "DELETE")
    @DeleteMapping("/{id}")
    public ApiResult<Void> deleteUser(@PathVariable("id") Long userId) {
        userService.deleteUser(userId);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:user:reset-pwd')")
    @AuditLog(module = "用户管理", action = "UPDATE")
    @PostMapping("/reset-password")
    public ApiResult<Void> resetPassword(@Valid @RequestBody UserResetPwdDTO dto) {
        userService.resetUserPassword(dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:user:unlock')")
    @AuditLog(module = "用户管理", action = "UPDATE")
    @PostMapping("/{id}/unlock")
    public ApiResult<Void> unlockUser(@PathVariable("id") Long userId) {
        userService.unlockUserAccount(userId);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:user:kick')")
    @AuditLog(module = "用户管理", action = "UPDATE")
    @PostMapping("/{id}/kick")
    public ApiResult<Void> kickUser(@PathVariable("id") Long userId) {
        userService.forceKickUser(userId);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:user:export')")
    @RateLimit(limitType = RateLimit.LimitType.USER, maxRequests = 10, windowSeconds = 60)
    @AuditLog(module = "用户管理", action = "EXPORT")
    @GetMapping("/export")
    public void exportUsers(UserQueryDTO query, HttpServletResponse response) {
        ExcelUtils.export(response, "系统用户列表", "用户台账",
                UserExportExcelVO.class, userService.listUsersForExport(query));
    }
}
