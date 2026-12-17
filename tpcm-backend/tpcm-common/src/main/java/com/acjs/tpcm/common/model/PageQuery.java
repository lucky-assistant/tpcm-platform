package com.acjs.tpcm.common.model;

import java.io.Serializable;

/**
 * 通用基础分页查询入参基类
 * <p>
 * 内置页码下限与每页最大条数（500 条）保护，防止恶意大分页请求撑爆服务端内存。
 * </p>
 */
public class PageQuery implements Serializable {

    private static final int MAX_PAGE_SIZE = 500;

    /**
     * 页码，默认第 1 页
     */
    private Integer pageNum = 1;

    /**
     * 每页大小，默认 10 条，最大不超过 500 条
     */
    private Integer pageSize = 10;

    public int safePageNum() {
        return (pageNum == null || pageNum < 1) ? 1 : pageNum;
    }

    public int safePageSize() {
        if (pageSize == null || pageSize < 1) {
            return 10;
        }
        return Math.min(pageSize, MAX_PAGE_SIZE);
    }

    public Integer getPageNum() {
        return pageNum;
    }

    public void setPageNum(Integer pageNum) {
        this.pageNum = pageNum;
    }

    public Integer getPageSize() {
        return pageSize;
    }

    public void setPageSize(Integer pageSize) {
        this.pageSize = pageSize;
    }
}
