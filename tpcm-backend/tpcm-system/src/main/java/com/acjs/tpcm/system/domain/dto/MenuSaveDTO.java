package com.acjs.tpcm.system.domain.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 动态菜单与按钮权限资源新增/修改入参
 */
public class MenuSaveDTO {
    private Long id;
    private Long parentId = 0L;

    @NotBlank(message = "菜单名称不能为空")
    @Size(max = 64, message = "菜单名称不能超过64个字符")
    private String menuName;

    /** 资源类型：1-目录，2-页面菜单，3-功能按钮 */
    @NotNull(message = "资源类型不能为空")
    private Integer menuType;

    @Size(max = 100, message = "权限标识不能超过100个字符")
    private String permCode;
    @Size(max = 64, message = "授权模块编码不能超过64个字符")
    private String licenseModule;
    @Size(max = 200, message = "路由地址不能超过200个字符")
    private String routePath;
    @Size(max = 200, message = "组件路径不能超过200个字符")
    private String componentPath;
    @Size(max = 64, message = "图标名称不能超过64个字符")
    private String iconName;
    @Min(value = 0, message = "显示标记只能为 0 或 1")
    @Max(value = 1, message = "显示标记只能为 0 或 1")
    private Integer visibleFlag = 1;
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

    public Long getParentId() {
        return parentId;
    }

    public void setParentId(Long parentId) {
        this.parentId = parentId;
    }

    public String getMenuName() {
        return menuName;
    }

    public void setMenuName(String menuName) {
        this.menuName = menuName;
    }

    public Integer getMenuType() {
        return menuType;
    }

    public void setMenuType(Integer menuType) {
        this.menuType = menuType;
    }

    public String getPermCode() {
        return permCode;
    }

    public void setPermCode(String permCode) {
        this.permCode = permCode;
    }

    public String getLicenseModule() {
        return licenseModule;
    }

    public void setLicenseModule(String licenseModule) {
        this.licenseModule = licenseModule;
    }

    public String getRoutePath() {
        return routePath;
    }

    public void setRoutePath(String routePath) {
        this.routePath = routePath;
    }

    public String getComponentPath() {
        return componentPath;
    }

    public void setComponentPath(String componentPath) {
        this.componentPath = componentPath;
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
