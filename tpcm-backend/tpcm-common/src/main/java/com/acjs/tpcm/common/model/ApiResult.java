package com.acjs.tpcm.common.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.acjs.tpcm.common.enums.IResultCode;
import com.acjs.tpcm.common.enums.ResultCode;
import org.slf4j.MDC;

import java.io.Serializable;

/**
 * 全局统一 API 响应包装类
 * <p>
 * 全站所有 REST 接口统一返回结构：{ code, message, data, traceId, timestamp }。
 * 自动从 SLF4J MDC 上下文中提取当前请求链路追踪码 {@code traceId}，便于前端报错时快速定位服务端日志。
 * </p>
 *
 * @param <T> 响应业务数据载荷类型
 */
public class ApiResult<T> implements Serializable {

    /**
     * MDC 中存放全链路追踪码的标准键名
     */
    public static final String TRACE_ID_KEY = "traceId";

    /**
     * 业务状态码（200 表示成功）
     */
    private int code;

    /**
     * 提示消息
     */
    private String message;

    /**
     * 响应业务数据
     */
    private T data;

    /**
     * 全链路请求追踪码
     */
    private String traceId;

    /**
     * 响应生成时的毫秒时间戳
     */
    private long timestamp;

    public ApiResult() {
        this.timestamp = System.currentTimeMillis();
        this.traceId = MDC.get(TRACE_ID_KEY);
    }

    public ApiResult(int code, String message, T data) {
        this();
        this.code = code;
        this.message = message;
        this.data = data;
    }

    public static <T> ApiResult<T> ok() {
        return new ApiResult<>(ResultCode.SUCCESS.getCode(), ResultCode.SUCCESS.getMessage(), null);
    }

    public static <T> ApiResult<T> ok(T data) {
        return new ApiResult<>(ResultCode.SUCCESS.getCode(), ResultCode.SUCCESS.getMessage(), data);
    }

    public static <T> ApiResult<T> ok(String message, T data) {
        return new ApiResult<>(ResultCode.SUCCESS.getCode(), message, data);
    }

    public static <T> ApiResult<T> fail(String message) {
        return new ApiResult<>(ResultCode.BAD_REQUEST.getCode(), message, null);
    }

    public static <T> ApiResult<T> fail(IResultCode resultCode) {
        return new ApiResult<>(resultCode.getCode(), resultCode.getMessage(), null);
    }

    public static <T> ApiResult<T> fail(IResultCode resultCode, String customMessage) {
        return new ApiResult<>(resultCode.getCode(), customMessage, null);
    }

    public static <T> ApiResult<T> fail(int code, String message) {
        return new ApiResult<>(code, message, null);
    }

    @JsonIgnore
    public boolean isSuccess() {
        return this.code == ResultCode.SUCCESS.getCode();
    }

    public int getCode() {
        return code;
    }

    public void setCode(int code) {
        this.code = code;
    }

    public String getMessage() {
        return message;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public T getData() {
        return data;
    }

    public void setData(T data) {
        this.data = data;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public void setTimestamp(long timestamp) {
        this.timestamp = timestamp;
    }
}
