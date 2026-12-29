package com.acjs.tpcm.system.controller;

import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.framework.audit.AuditLog;
import com.acjs.tpcm.framework.web.annotation.RepeatSubmit;
import com.acjs.tpcm.system.domain.dto.DictItemSaveDTO;
import com.acjs.tpcm.system.domain.dto.DictTypeSaveDTO;
import com.acjs.tpcm.system.domain.entity.SysDictItem;
import com.acjs.tpcm.system.domain.entity.SysDictType;
import com.acjs.tpcm.system.domain.vo.DictRuntimeVO;
import com.acjs.tpcm.system.service.SysDictService;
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
 * 系统数据字典类型与字典项管理控制器
 */
@RestController
@RequestMapping("/system/dicts")
public class SysDictController {

    private final SysDictService dictService;

    public SysDictController(SysDictService dictService) {
        this.dictService = dictService;
    }

    @PreAuthorize("@perm.has('sys:dict:view')")
    @GetMapping("/types")
    public ApiResult<List<SysDictType>> listDictTypes(
            @RequestParam(value = "keyword", required = false) String keyword) {
        return ApiResult.ok(dictService.listDictTypes(keyword));
    }

    @PreAuthorize("@perm.has('sys:dict:create')")
    @RepeatSubmit
    @AuditLog(module = "数据字典", action = "CREATE")
    @PostMapping("/types")
    public ApiResult<Void> createDictType(@Valid @RequestBody DictTypeSaveDTO dto) {
        dto.setId(null);
        dictService.saveDictType(dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:dict:update')")
    @RepeatSubmit
    @AuditLog(module = "数据字典", action = "UPDATE")
    @PutMapping("/types")
    public ApiResult<Void> updateDictType(@Valid @RequestBody DictTypeSaveDTO dto) {
        if (dto.getId() == null) {
            throw new BizException("修改字典类型必须传入目标ID");
        }
        dictService.saveDictType(dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:dict:delete')")
    @AuditLog(module = "数据字典", action = "DELETE")
    @DeleteMapping("/types/{id}")
    public ApiResult<Void> deleteDictType(@PathVariable("id") Long id) {
        dictService.deleteDictType(id);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:dict:view')")
    @GetMapping("/items")
    public ApiResult<List<SysDictItem>> listDictItems(@RequestParam("dictCode") String dictCode) {
        return ApiResult.ok(dictService.listItemsByCodeForManage(dictCode));
    }

    @PreAuthorize("@perm.has('sys:dict:create')")
    @RepeatSubmit
    @AuditLog(module = "数据字典", action = "CREATE")
    @PostMapping("/items")
    public ApiResult<Void> createDictItem(@Valid @RequestBody DictItemSaveDTO dto) {
        dto.setId(null);
        dictService.saveDictItem(dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:dict:update')")
    @RepeatSubmit
    @AuditLog(module = "数据字典", action = "UPDATE")
    @PutMapping("/items")
    public ApiResult<Void> updateDictItem(@Valid @RequestBody DictItemSaveDTO dto) {
        if (dto.getId() == null) {
            throw new BizException("修改字典项必须传入目标ID");
        }
        dictService.saveDictItem(dto);
        return ApiResult.ok();
    }

    @PreAuthorize("@perm.has('sys:dict:delete')")
    @AuditLog(module = "数据字典", action = "DELETE")
    @DeleteMapping("/items/{id}")
    public ApiResult<Void> deleteDictItem(@PathVariable("id") Long id) {
        dictService.deleteDictItem(id);
        return ApiResult.ok();
    }

    @GetMapping("/data/{dictCode}")
    public ApiResult<List<SysDictItem>> listEnabledDictData(@PathVariable("dictCode") String dictCode) {
        return ApiResult.ok(dictService.listEnabledItemsByCode(dictCode));
    }

    @GetMapping("/runtime/{dictCode}")
    public ApiResult<DictRuntimeVO> getRuntimeDict(@PathVariable("dictCode") String dictCode) {
        return ApiResult.ok(dictService.getRuntimeDict(dictCode));
    }

    @PreAuthorize("@perm.has('sys:dict:update')")
    @RepeatSubmit
    @AuditLog(module = "数据字典", action = "UPDATE")
    @PostMapping("/refresh-cache")
    public ApiResult<Void> refreshCache() {
        dictService.refreshAllCache();
        return ApiResult.ok();
    }
}
