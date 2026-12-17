package com.acjs.tpcm.system.controller;

import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.framework.audit.AuditLog;
import com.acjs.tpcm.framework.web.annotation.RepeatSubmit;
import com.acjs.tpcm.system.domain.dto.MenuSaveDTO;
import com.acjs.tpcm.system.domain.vo.MenuTreeVO;
import com.acjs.tpcm.system.service.SysMenuService;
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
 * 动态菜单与三级按钮权限资源维护控制器
 */
@RestController
@RequestMapping("/system/menus")
public class SysMenuController {

    private final SysMenuService menuService;

    public SysMenuController(SysMenuService menuService) {
        this.menuService = menuService;
    }

    @PreAuthorize("@perm.has('sys:menu:view')")
    @GetMapping("/tree")
    public ApiResult<List<MenuTreeVO>> listMenuTree(
            @RequestParam(value = "keyword", required = false) String keyword) {
        return ApiResult.ok(menuService.listManageMenuTree(keyword));
    }

    @PreAuthorize("@perm.has('sys:menu:create')")
    @RepeatSubmit
    @AuditLog(module = "菜单与权限", action = "CREATE")
    @PostMapping
    public ApiResult<Void> createMenu(@Valid @RequestBody MenuSaveDTO dto) {
        dto.setId(null);
        menuService.saveMenu(dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:menu:update')")
    @RepeatSubmit
    @AuditLog(module = "菜单与权限", action = "UPDATE")
    @PutMapping
    public ApiResult<Void> updateMenu(@Valid @RequestBody MenuSaveDTO dto) {
        if (dto.getId() == null) {
            throw new BizException("修改菜单必须传入目标菜单ID");
        }
        menuService.saveMenu(dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:menu:delete')")
    @AuditLog(module = "菜单与权限", action = "DELETE")
    @DeleteMapping("/{id}")
    public ApiResult<Void> deleteMenu(@PathVariable("id") Long menuId) {
        menuService.deleteMenu(menuId);
        return ApiResult.ok();
    }
}
