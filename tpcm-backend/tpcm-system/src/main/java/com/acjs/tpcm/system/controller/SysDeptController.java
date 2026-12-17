package com.acjs.tpcm.system.controller;

import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.framework.audit.AuditLog;
import com.acjs.tpcm.framework.web.annotation.RepeatSubmit;
import com.acjs.tpcm.system.domain.dto.DeptSaveDTO;
import com.acjs.tpcm.system.domain.vo.DeptTreeVO;
import com.acjs.tpcm.system.service.SysDeptService;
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
 * 组织部门树维护控制器
 */
@RestController
@RequestMapping("/system/depts")
public class SysDeptController {

    private final SysDeptService deptService;

    public SysDeptController(SysDeptService deptService) {
        this.deptService = deptService;
    }

    @PreAuthorize("@perm.hasAny('sys:dept:view', 'sys:user:view', 'sys:role:view')")
    @GetMapping("/tree")
    public ApiResult<List<DeptTreeVO>> listDeptTree(
            @RequestParam(value = "keyword", required = false) String keyword,
            @RequestParam(value = "statusFlag", required = false) Integer statusFlag) {
        return ApiResult.ok(deptService.listDeptTree(keyword, statusFlag));
    }

    @PreAuthorize("@perm.has('sys:dept:create')")
    @RepeatSubmit
    @AuditLog(module = "组织部门", action = "CREATE")
    @PostMapping
    public ApiResult<Void> createDept(@Valid @RequestBody DeptSaveDTO dto) {
        dto.setId(null);
        deptService.saveDept(dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:dept:update')")
    @RepeatSubmit
    @AuditLog(module = "组织部门", action = "UPDATE")
    @PutMapping
    public ApiResult<Void> updateDept(@Valid @RequestBody DeptSaveDTO dto) {
        if (dto.getId() == null) {
            throw new BizException("修改部门必须传入目标部门ID");
        }
        deptService.saveDept(dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:dept:delete')")
    @AuditLog(module = "组织部门", action = "DELETE")
    @DeleteMapping("/{id}")
    public ApiResult<Void> deleteDept(@PathVariable("id") Long deptId) {
        deptService.deleteDept(deptId);
        return ApiResult.ok();
    }
}
