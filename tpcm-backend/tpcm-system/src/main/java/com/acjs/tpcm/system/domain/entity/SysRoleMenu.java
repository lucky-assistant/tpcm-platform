package com.acjs.tpcm.system.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 角色与菜单权限关联表实体 (对应表 sys_role_menu)
 */
@TableName("sys_role_menu")
public class SysRoleMenu {

    /** 关联主键ID */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 角色ID */
    private Long roleId;

    /** 菜单或按钮权限ID */
    private Long menuId;

    /** 授权时间 */
    private LocalDateTime createTime;

    public SysRoleMenu() {
    }

    public SysRoleMenu(Long roleId, Long menuId, LocalDateTime createTime) {
        this.roleId = roleId;
        this.menuId = menuId;
        this.createTime = createTime;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getRoleId() {
        return roleId;
    }

    public void setRoleId(Long roleId) {
        this.roleId = roleId;
    }

    public Long getMenuId() {
        return menuId;
    }

    public void setMenuId(Long menuId) {
        this.menuId = menuId;
    }

    public LocalDateTime getCreateTime() {
        return createTime;
    }

    public void setCreateTime(LocalDateTime createTime) {
        this.createTime = createTime;
    }
}
