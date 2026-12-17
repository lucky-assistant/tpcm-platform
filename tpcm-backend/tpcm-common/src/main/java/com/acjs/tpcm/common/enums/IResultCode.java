package com.acjs.tpcm.common.enums;

import com.acjs.tpcm.common.model.ApiResult;

/**
 * 全局标准响应状态码契约接口
 * <p>
 * 所有系统通用状态码枚举（{@link ResultCode}）与各业务模块自定义错误码枚举均统一实现本接口，
 * 便于全局异常处理器与统一响应体 {@link ApiResult} 标准化封装返回。
 * </p>
 */
public interface IResultCode {

    /**
     * 获取业务状态码（约定：200 代表成功，其余代表各类细分错误）
     *
     * @return 状态码整数
     */
    int getCode();

    /**
     * 获取面向用户或调用方的可读中文提示文案
     *
     * @return 状态提示文案
     */
    String getMessage();
}
