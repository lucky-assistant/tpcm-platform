package com.acjs.tpcm.system.domain.vo;

import java.util.ArrayList;
import java.util.List;

/**
 * 三级标准权限树节点视图对象（1-模块目录 -> 2-页面菜单 -> 3-功能按钮）
 */
public class PermTreeVO {
    private Long id;
    private Long parentId;
    private String permName;
    private Integer permType;
    private String permCode;
    private String routePath;
    private String iconName;
    private Integer sortOrder;
    private List<PermTreeVO> children = new ArrayList<>();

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

    public String getPermName() {
        return permName;
    }

    public void setPermName(String permName) {
        this.permName = permName;
    }

    public Integer getPermType() {
        return permType;
    }

    public void setPermType(Integer permType) {
        this.permType = permType;
    }

    public String getPermCode() {
        return permCode;
    }

    public void setPermCode(String permCode) {
        this.permCode = permCode;
    }

    public String getRoutePath() {
        return routePath;
    }

    public void setRoutePath(String routePath) {
        this.routePath = routePath;
    }

    public String getIconName() {
        return iconName;
    }

    public void setIconName(String iconName) {
        this.iconName = iconName;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
    }

    public List<PermTreeVO> getChildren() {
        return children;
    }

    public void setChildren(List<PermTreeVO> children) {
        this.children = children;
    }
}
