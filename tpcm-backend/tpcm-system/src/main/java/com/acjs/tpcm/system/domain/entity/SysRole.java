package com.acjs.tpcm.system.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.acjs.tpcm.framework.orm.BaseEntity;

/**
 * 系统角色表实体 (对应表 sys_role)
 */
@TableName("sys_role")
public class SysRole extends BaseEntity {

    /** 角色唯一编码（归一化小写） */
    private String roleCode;

    /** 角色中文名称（未删除角色内唯一） */
    private String roleName;

    /** 数据权限范围（1-全部，2-自定义部门，3-本部门及以下，4-仅本部门，5-仅本人） */
    private Integer dataScope;

    /** 显示排序号 */
    private Integer sortOrder;

    /** 角色状态（1-启用，0-停用） */
    private Integer statusFlag;

    /** 系统内置标记（1-内置不可删，0-自定义） */
    private Integer builtinFlag;

    /** 备注说明 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remarkText;

    /** 逻辑删除标识（0-未删除，删除时写入自身主键 ID） */
    @TableLogic(value = "0", delval = "id")
    private Long deletedId;

    public String getRoleCode() {
        return roleCode;
    }

    public void setRoleCode(String roleCode) {
        this.roleCode = roleCode;
    }

    public String getRoleName() {
        return roleName;
    }

    public void setRoleName(String roleName) {
        this.roleName = roleName;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
    }

    public Integer getStatusFlag() {
        return statusFlag;
    }

    public void setStatusFlag(Integer statusFlag) {
        this.statusFlag = statusFlag;
    }

    public Integer getBuiltinFlag() {
        return builtinFlag;
    }

    public void setBuiltinFlag(Integer builtinFlag) {
        this.builtinFlag = builtinFlag;
    }

    public String getRemarkText() {
        return remarkText;
    }

    public void setRemarkText(String remarkText) {
        this.remarkText = remarkText;
    }

    public Integer getDataScope() {
        return dataScope;
    }

    public void setDataScope(Integer dataScope) {
        this.dataScope = dataScope;
    }

    public Long getDeletedId() {
        return deletedId;
    }

    public void setDeletedId(Long deletedId) {
        this.deletedId = deletedId;
    }
}
