package com.acjs.tpcm.system.domain.dto;

import jakarta.validation.constraints.NotNull;

/**
 * 管理员重置用户密码为系统默认初始密码入参
 */
public class UserResetPwdDTO {
    @NotNull(message = "目标用户ID不能为空")
    private Long userId;

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }
}
