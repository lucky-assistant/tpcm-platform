package com.acjs.tpcm.common.model;

import java.io.Serializable;
import java.util.Collections;
import java.util.List;

/**
 * 通用分页查询结果模型（黄金 7 字段）
 * <p>
 * 不耦合任何特定 ORM 框架（如 MyBatis-Plus 的 IPage），保证跨项目、跨持久层框架的纯粹通用性。
 * 在保留 {@code records / total / pageNum / pageSize} 的基础上，自动派生计算
 * {@code pages / hasPrevious / hasNext}，同时满足 PC 管理表格、移动端加载更多与 OpenAPI 分页拉取场景。
 * </p>
 *
 * @param <T> 列表元素类型
 */
public class PageResult<T> implements Serializable {

    /**
     * 当前页数据列表
     */
    private List<T> records;

    /**
     * 满足条件的总记录条数
     */
    private long total;

    /**
     * 当前页码（从 1 开始）
     */
    private long pageNum;

    /**
     * 每页条数
     */
    private long pageSize;

    /**
     * 总页数（即最大页码）
     */
    private long pages;

    /**
     * 是否存在上一页
     */
    private boolean hasPrevious;

    /**
     * 是否存在下一页
     */
    private boolean hasNext;

    public PageResult() {
        this.records = Collections.emptyList();
    }

    public PageResult(List<T> records, long total, long pageNum, long pageSize) {
        this.records = records == null ? Collections.emptyList() : records;
        this.total = Math.max(0L, total);
        this.pageNum = pageNum;
        this.pageSize = pageSize;
        recomputeMeta();
    }

    public static <T> PageResult<T> empty(long pageNum, long pageSize) {
        return new PageResult<>(Collections.emptyList(), 0L, pageNum, pageSize);
    }

    public static <T> PageResult<T> of(List<T> records, long total, long pageNum, long pageSize) {
        return new PageResult<>(records, total, pageNum, pageSize);
    }

    /**
     * 根据 total / pageNum / pageSize 自动重算总页数及前后页标识
     */
    private void recomputeMeta() {
        long safeTotal = Math.max(0L, this.total);
        this.pages = (this.pageSize <= 0L || safeTotal == 0L)
                ? 0L
                : (safeTotal - 1L) / this.pageSize + 1L;
        this.hasPrevious = this.pages > 0L && this.pageNum > 1L;
        this.hasNext = this.pages > 0L && this.pageNum >= 1L && this.pageNum < this.pages;
    }

    public List<T> getRecords() {
        return records;
    }

    public void setRecords(List<T> records) {
        this.records = records == null ? Collections.emptyList() : records;
    }

    public long getTotal() {
        return total;
    }

    public void setTotal(long total) {
        this.total = Math.max(0L, total);
        recomputeMeta();
    }

    public long getPageNum() {
        return pageNum;
    }

    public void setPageNum(long pageNum) {
        this.pageNum = pageNum;
        recomputeMeta();
    }

    public long getPageSize() {
        return pageSize;
    }

    public void setPageSize(long pageSize) {
        this.pageSize = pageSize;
        recomputeMeta();
    }

    public long getPages() {
        return pages;
    }

    public void setPages(long pages) {
        this.pages = Math.max(0L, pages);
    }

    public boolean isHasPrevious() {
        return hasPrevious;
    }

    public void setHasPrevious(boolean hasPrevious) {
        this.hasPrevious = hasPrevious;
    }

    public boolean isHasNext() {
        return hasNext;
    }

    public void setHasNext(boolean hasNext) {
        this.hasNext = hasNext;
    }
}
