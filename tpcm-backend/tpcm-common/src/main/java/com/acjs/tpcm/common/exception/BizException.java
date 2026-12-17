package com.acjs.tpcm.common.exception;

import com.acjs.tpcm.common.enums.IResultCode;
import com.acjs.tpcm.common.enums.ResultCode;

/**
 * 统一受控业务异常类
 * <p>
 * 在 Service 层校验业务规则不通过时直接抛出本异常，
 * 由框架层全局异常处理器统一捕获并转换为标准 JSON 响应体，避免在业务层到处拼装错误返回结构。
 * </p>
 */
public class BizException extends RuntimeException {

    private final int code;

    public BizException(String message) {
        super(message);
        this.code = ResultCode.BAD_REQUEST.getCode();
    }

    public BizException(String message, Throwable cause) {
        super(message, cause);
        this.code = ResultCode.BAD_REQUEST.getCode();
    }

    public BizException(IResultCode resultCode) {
        super(resultCode.getMessage());
        this.code = resultCode.getCode();
    }

    public BizException(IResultCode resultCode, String customMessage) {
        super(customMessage);
        this.code = resultCode.getCode();
    }

    public BizException(IResultCode resultCode, String customMessage, Throwable cause) {
        super(customMessage, cause);
        this.code = resultCode.getCode();
    }

    public BizException(int code, String message) {
        super(message);
        this.code = code;
    }

    public BizException(int code, String message, Throwable cause) {
        super(message, cause);
        this.code = code;
    }

    public int getCode() {
        return code;
    }
}
