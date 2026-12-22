package com.acjs.tpcm.system.domain.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 动态菜单受控编辑入参
 * <p>
 * 仅允许维护展示属性与启停状态；parentId、menuType、permCode、routePath、componentPath 与 licenseModule
 * 属于出厂技术与授权边界元数据，严禁通过 HTTP 接口新增或修改。
 * </p>
 */
public class MenuSaveDTO {

    private Long id;

    @NotBlank(message = "菜单名称不能为空")
    @Size(max = 64, message = "菜单名称不能超过64个字符")
    private String menuName;

    @Size(max = 64, message = "图标名称不能超过64个字符")
    private String iconName;

    @Min(value = 0, message = "显示标记只能为 0 或 1")
    @Max(value = 1, message = "显示标记只能为 0 或 1")
    private Integer visibleFlag;

    private Integer sortOrder;

    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer statusFlag;

    @Size(max = 500, message = "备注不能超过500个字符")
    private String remarkText;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getMenuName() {
        return menuName;
    }

    public void setMenuName(String menuName) {
        this.menuName = menuName;
    }

    public String getIconName() {
        return iconName;
    }

    public void setIconName(String iconName) {
        this.iconName = iconName;
    }

    public Integer getVisibleFlag() {
        return visibleFlag;
    }

    public void setVisibleFlag(Integer visibleFlag) {
        this.visibleFlag = visibleFlag;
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
