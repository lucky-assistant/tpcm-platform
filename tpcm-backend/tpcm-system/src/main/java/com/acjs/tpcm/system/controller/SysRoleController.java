package com.acjs.tpcm.system.controller;

import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.framework.audit.AuditLog;
import com.acjs.tpcm.framework.web.annotation.RepeatSubmit;
import com.acjs.tpcm.system.domain.dto.RoleGrantPermDTO;
import com.acjs.tpcm.system.domain.dto.RoleSaveDTO;
import com.acjs.tpcm.system.domain.entity.SysRole;
import com.acjs.tpcm.system.domain.vo.PermTreeVO;
import com.acjs.tpcm.system.service.SysRolePermService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * RBAC 角色维护与三级资源树赋权控制器
 */
@RestController
@RequestMapping("/system/roles")
public class SysRoleController {

    private final SysRolePermService rolePermService;

    public SysRoleController(SysRolePermService rolePermService) {
        this.rolePermService = rolePermService;
    }

    @PreAuthorize("@perm.has('sys:role:view')")
    @GetMapping("/list")
    public ApiResult<List<SysRole>> listAllRoles(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "statusFlag", required = false) Integer statusFlag) {
        return ApiResult.ok(rolePermService.listAllRoles(keyword, statusFlag));
    }

    @PreAuthorize("@perm.hasAny('sys:user:view', 'sys:user:create', 'sys:user:update', 'sys:role:view')")
    @GetMapping("/enabled")
    public ApiResult<List<SysRole>> listEnabledRoles() {
        return ApiResult.ok(rolePermService.listEnabledRoles());
    }

    @PreAuthorize("@perm.has('sys:role:create')")
    @RepeatSubmit
    @AuditLog(module = "角色与权限", action = "CREATE")
    @PostMapping
    public ApiResult<Void> createRole(@Valid @RequestBody RoleSaveDTO dto) {
        dto.setId(null);
        rolePermService.saveRole(dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:role:update')")
    @RepeatSubmit
    @AuditLog(module = "角色与权限", action = "UPDATE")
    @PutMapping
    public ApiResult<Void> updateRole(@Valid @RequestBody RoleSaveDTO dto) {
        if (dto.getId() == null) {
            throw new BizException("修改角色必须传入目标角色ID");
        }
        rolePermService.saveRole(dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:role:delete')")
    @AuditLog(module = "角色与权限", action = "DELETE")
    @DeleteMapping("/{id}")
    public ApiResult<Void> deleteRole(@PathVariable("id") Long roleId) {
        rolePermService.deleteRole(roleId);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:role:view')")
    @GetMapping("/perm-tree")
    public ApiResult<List<PermTreeVO>> listFullPermTree() {
        return ApiResult.ok(rolePermService.listFullPermTree());
    }

    @PreAuthorize("@perm.has('sys:role:view')")
    @GetMapping("/{roleId}/perm-ids")
    public ApiResult<List<Long>> listRolePermIds(@PathVariable("roleId") Long roleId) {
        return ApiResult.ok(rolePermService.listPermIdsByRoleId(roleId));
    }

    @PreAuthorize("@perm.has('sys:role:view')")
    @GetMapping("/{roleId}/dept-ids")
    public ApiResult<List<Long>> listRoleDeptIds(@PathVariable("roleId") Long roleId) {
        return ApiResult.ok(rolePermService.listDeptIdsByRoleId(roleId));
    }

    @PreAuthorize("@perm.has('sys:role:grant')")
    @RepeatSubmit
    @AuditLog(module = "角色与权限", action = "GRANT")
    @RequestMapping(value = "/grant-perms", method = {RequestMethod.PUT, RequestMethod.POST})
    public ApiResult<Void> grantRolePerms(@Valid @RequestBody RoleGrantPermDTO dto) {
        rolePermService.grantRolePerms(dto);
        return ApiResult.ok();
    }
}
