package com.acjs.tpcm.system.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.acjs.tpcm.framework.orm.BaseEntity;

/**
 * 数据字典数据项表实体 (对应表 sys_dict_item)
 */
@TableName("sys_dict_item")
public class SysDictItem extends BaseEntity {

    /** 所属字典类型编码 */
    private String dictCode;

    /** 前端展示标签名称 */
    private String itemLabel;

    /** 实际存储键值 */
    private String itemValue;

    /** 标签展示样式（primary / success / warning / danger / info） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String tagStyle;

    /** 显示排序号 */
    private Integer sortOrder;

    /** 启用状态（1-启用，0-停用） */
    private Integer statusFlag;

    /** 系统内置标识（1-系统预置内置，0-用户自定义） */
    private Integer builtinFlag;

    /** 备注说明 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remarkText;

    public String getDictCode() {
        return dictCode;
    }

    public void setDictCode(String dictCode) {
        this.dictCode = dictCode;
    }

    public String getItemLabel() {
        return itemLabel;
    }

    public void setItemLabel(String itemLabel) {
        this.itemLabel = itemLabel;
    }

    public String getItemValue() {
        return itemValue;
    }

    public void setItemValue(String itemValue) {
        this.itemValue = itemValue;
    }

    public String getTagStyle() {
        return tagStyle;
    }

    public void setTagStyle(String tagStyle) {
        this.tagStyle = tagStyle;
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
}
