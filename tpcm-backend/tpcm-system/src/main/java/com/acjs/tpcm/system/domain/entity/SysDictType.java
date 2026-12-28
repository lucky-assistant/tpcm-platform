package com.acjs.tpcm.system.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.acjs.tpcm.framework.orm.BaseEntity;

/**
 * 数据字典类型主表实体 (对应表 sys_dict_type)
 */
@TableName("sys_dict_type")
public class SysDictType extends BaseEntity {

    /** 字典类型唯一编码（归一化小写） */
    private String dictCode;

    /** 字典类型中文名称 */
    private String dictName;

    /** 启用状态（1-启用，0-停用） */
    private Integer statusFlag;

    /** 系统内置标识（1-系统预置内置，0-用户自定义） */
    private Integer builtinFlag;

    /** 备注说明 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remarkText;

    /** 逻辑删除标识（0-未删除，删除时写入自身主键 ID） */
    @TableLogic(value = "0", delval = "id")
    private Long deletedId;

    public String getDictCode() {
        return dictCode;
    }

    public void setDictCode(String dictCode) {
        this.dictCode = dictCode;
    }

    public String getDictName() {
        return dictName;
    }

    public void setDictName(String dictName) {
        this.dictName = dictName;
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

    public Long getDeletedId() {
        return deletedId;
    }

    public void setDeletedId(Long deletedId) {
        this.deletedId = deletedId;
    }
}
