package com.acjs.tpcm.system.domain.dto;

import com.acjs.tpcm.common.model.PageQuery;

/**
 * 系统用户分页查询入参
 */
public class UserQueryDTO extends PageQuery {
    private String keyword;
    private Integer statusFlag;
    private Long deptId;

    public String getKeyword() {
        return keyword;
    }

    public void setKeyword(String keyword) {
        this.keyword = keyword;
    }

    public Integer getStatusFlag() {
        return statusFlag;
    }

    public void setStatusFlag(Integer statusFlag) {
        this.statusFlag = statusFlag;
    }

    public Long getDeptId() {
        return deptId;
    }

    public void setDeptId(Long deptId) {
        this.deptId = deptId;
    }
}
