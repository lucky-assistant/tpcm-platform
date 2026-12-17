package com.acjs.tpcm.system.domain.dto;

import jakarta.validation.constraints.NotNull;

import java.util.ArrayList;
import java.util.List;

/**
 * 角色一键勾选赋权请求入参
 */
public class RoleGrantPermDTO {
    @NotNull(message = "角色ID不能为空")
    private Long roleId;

    /** 选中的权限资源节点 ID 列表（可为空列表表示清空全部权限） */
    private List<Long> permIds = new ArrayList<>();

    public Long getRoleId() {
        return roleId;
    }

    public void setRoleId(Long roleId) {
        this.roleId = roleId;
    }

    public List<Long> getPermIds() {
        return permIds;
    }

    public void setPermIds(List<Long> permIds) {
        this.permIds = permIds;
    }
}
