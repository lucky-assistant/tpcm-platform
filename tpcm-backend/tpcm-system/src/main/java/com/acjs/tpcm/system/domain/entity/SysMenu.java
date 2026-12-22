package com.acjs.tpcm.system.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.acjs.tpcm.framework.orm.BaseEntity;

/**
 * 系统三级菜单与权限资源表实体 (对应表 sys_menu)
 * <p>
 * menuType: 1-目录，2-页面菜单，3-功能按钮/API权限
 * </p>
 */
@TableName("sys_menu")
public class SysMenu extends BaseEntity {

    /** 父节点ID（0 为顶层目录） */
    private Long parentId;

    /** 菜单或按钮显示名称 */
    private String menuName;

    /** 资源类型（1-目录，2-页面菜单，3-功能按钮） */
    private Integer menuType;

    /** 权限标识码（如 sys:user:create） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String permCode;

    /** 授权模块编码（NULL 表示基础必选或继承上级目录/菜单的授权模块） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String licenseModule;

    /** 前端路由路径或外链地址 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String routePath;

    /** 前端视图组件路径（相对 src/views，不含 .vue 后缀） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String componentPath;

    /** 侧边栏图标名称（Element Plus 图标名） */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String iconName;

    /** 菜单可见性（1-侧边栏显示，0-隐藏） */
    private Integer visibleFlag;

    /** 显示排序号 */
    private Integer sortOrder;

    /** 启用状态（1-启用，0-停用） */
    private Integer statusFlag;

    /** 备注说明 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remarkText;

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
