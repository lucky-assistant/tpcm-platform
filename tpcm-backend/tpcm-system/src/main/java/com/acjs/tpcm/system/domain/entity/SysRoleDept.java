package com.acjs.tpcm.system.domain.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 角色自定义数据权限部门关联表实体 (对应表 sys_role_dept)
 */
@TableName("sys_role_dept")
public class SysRoleDept {

    /** 关联主键ID */
    @TableId(value = "id", type = IdType.ASSIGN_ID)
    private Long id;

    /** 角色ID */
    private Long roleId;

    /** 授权部门ID */
    private Long deptId;

    /** 授权时间 */
    private LocalDateTime createTime;

    public SysRoleDept() {
    }

    public SysRoleDept(Long roleId, Long deptId, LocalDateTime createTime) {
        this.roleId = roleId;
        this.deptId = deptId;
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

    public Long getDeptId() {
        return deptId;
    }

    public void setDeptId(Long deptId) {
        this.deptId = deptId;
    }

    public LocalDateTime getCreateTime() {
        return createTime;
    }

    public void setCreateTime(LocalDateTime createTime) {
        this.createTime = createTime;
    }
}
