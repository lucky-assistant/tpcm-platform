package com.acjs.tpcm.system.domain.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 数据字典项新增/修改入参
 */
public class DictItemSaveDTO {
    private Long id;

    @NotBlank(message = "所属字典编码不能为空")
    @Size(max = 64, message = "所属字典编码不能超过64个字符")
    private String dictCode;

    @NotBlank(message = "字典展示标签不能为空")
    @Size(max = 100, message = "字典展示标签不能超过100个字符")
    private String itemLabel;

    @NotBlank(message = "字典存储键值不能为空")
    @Size(max = 100, message = "字典存储键值不能超过100个字符")
    private String itemValue;

    @Size(max = 32, message = "标签样式不能超过32个字符")
    private String tagStyle = "primary";
    private Integer sortOrder = 1;
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer statusFlag = 1;
    @Size(max = 500, message = "备注不能超过500个字符")
    private String remarkText;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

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

    public String getRemarkText() {
        return remarkText;
    }

    public void setRemarkText(String remarkText) {
        this.remarkText = remarkText;
    }
}
