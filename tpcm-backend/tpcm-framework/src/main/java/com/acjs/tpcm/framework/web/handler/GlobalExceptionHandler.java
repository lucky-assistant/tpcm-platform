package com.acjs.tpcm.framework.web.handler;

import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.common.model.ApiResult;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.ConstraintViolationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BindException;
import org.springframework.validation.BindingResult;
import org.springframework.validation.ObjectError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.context.request.async.AsyncRequestTimeoutException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.stream.Collectors;

/**
 * 全局统一异常拦截与友好中文响应转换器
 * <p>
 * 确保任何受控业务异常、参数校验错误、数据库唯一索引并发冲突（第三道防重复添加防线）、
 * 权限不足、文件超大或未知服务端异常，全部返回带 {@code traceId} 的标准 {@link ApiResult} JSON 结构，
 * 同时在返回前清除 {@link HandlerMapping#PRODUCIBLE_MEDIA_TYPES_ATTRIBUTE}，防止 SSE 或文件流接口抛异常时触发 406 媒体协商崩溃。
 * </p>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @Value("${spring.servlet.multipart.max-file-size:1024MB}")
    private String maxUploadFileSize = "1024MB";

    @ExceptionHandler(BizException.class)
    public ResponseEntity<ApiResult<Object>> handleBizException(
            BizException ex, HttpServletRequest request, HttpServletResponse response) {
        log.warn("业务校验提示 [URI={}]: {}", request.getRequestURI(), ex.getMessage());
        ApiResult<Object> body = new ApiResult<>(ex.getCode(), ex.getMessage(), ex.getData());
        if (response != null && response.isCommitted()) {
            return null;
        }
        if (request != null) {
            request.removeAttribute(HandlerMapping.PRODUCIBLE_MEDIA_TYPES_ATTRIBUTE);
        }
        return ResponseEntity.status(HttpStatus.OK)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResult<Void>> handleValidationException(
            MethodArgumentNotValidException ex, HttpServletRequest request, HttpServletResponse response) {
        String msg = extractBindingErrorMessage(ex.getBindingResult(), "请求参数不合法");
        return jsonResponse(ApiResult.fail(ResultCode.BAD_REQUEST.getCode(), msg), request, response);
    }

    @ExceptionHandler(BindException.class)
    public ResponseEntity<ApiResult<Void>> handleBindException(
            BindException ex, HttpServletRequest request, HttpServletResponse response) {
        String msg = extractBindingErrorMessage(ex.getBindingResult(), "查询参数绑定失败");
        return jsonResponse(ApiResult.fail(ResultCode.BAD_REQUEST.getCode(), msg), request, response);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ApiResult<Void>> handleConstraintViolation(
            ConstraintViolationException ex, HttpServletRequest request, HttpServletResponse response) {
        String msg = ex.getConstraintViolations().stream()
                .map(ConstraintViolation::getMessage)
                .filter(m -> m != null && !m.isBlank())
                .collect(Collectors.joining("；"));
        return jsonResponse(ApiResult.fail(ResultCode.BAD_REQUEST.getCode(),
                msg.isBlank() ? "请求参数校验不通过" : msg), request, response);
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResult<Void>> handleTypeMismatch(
            MethodArgumentTypeMismatchException ex, HttpServletRequest request, HttpServletResponse response) {
        return jsonResponse(ApiResult.fail(ResultCode.BAD_REQUEST.getCode(),
                "请求参数 [" + ex.getName() + "] 格式或类型不正确"), request, response);
    }

    /**
     * 客户端主动关闭 SSE 标签页或中断文件下载连接属于正常网络行为，静默降级为 debug 日志，避免 ERROR 日志刷屏
     */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public ResponseEntity<ApiResult<Void>> handleClientDisconnect(
            AsyncRequestNotUsableException ex, HttpServletRequest request) {
        log.debug("客户端已主动断开连接 [URI={}]: {}", request.getRequestURI(), ex.getMessage());
        return null;
    }

    /**
     * SSE 长连接正常到达异步超时窗口时由客户端自动重连，静默结束即可，不落盘为 ERROR 告警。
     */
    @ExceptionHandler(AsyncRequestTimeoutException.class)
    public ResponseEntity<Void> handleAsyncRequestTimeout(
            AsyncRequestTimeoutException ex, HttpServletRequest request) {
        log.debug("异步长连接到达超时窗口 [URI={}]", request.getRequestURI());
        return null;
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResult<Void>> handleMissingParam(
            MissingServletRequestParameterException ex, HttpServletRequest request, HttpServletResponse response) {
        return jsonResponse(ApiResult.fail(ResultCode.BAD_REQUEST.getCode(), "缺少必填请求参数: " + ex.getParameterName()), request, response);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResult<Void>> handleJsonParseError(
            HttpMessageNotReadableException ex, HttpServletRequest request, HttpServletResponse response) {
        log.warn("请求体 JSON 解析失败: {}", ex.getMessage());
        return jsonResponse(ApiResult.fail(ResultCode.BAD_REQUEST.getCode(), "请求体 JSON 格式不正确或字段类型不匹配"), request, response);
    }

    /**
     * 第三道防重复添加物理铁底：捕获数据库唯一索引并发冲突异常，转换为友好中文提示
     */
    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<ApiResult<Void>> handleDuplicateKey(
            DuplicateKeyException ex, HttpServletRequest request, HttpServletResponse response) {
        log.warn("触发数据库唯一索引冲突拦截 [URI={}]: {}", request.getRequestURI(), ex.getMessage());
        return jsonResponse(ApiResult.fail(ResultCode.CONFLICT_DUPLICATE), request, response);
    }

    /**
     * 与 {@link com.acjs.tpcm.framework.security.config.SecurityConfig} 的 accessDeniedHandler 对齐，
     * 返回 HTTP 403 状态码与标准 {@link ApiResult}，保证方法级与过滤链级无权限响应一致。
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiResult<Void>> handleAccessDenied(
            AccessDeniedException ex, HttpServletRequest request, HttpServletResponse response) {
        return jsonResponse(HttpStatus.FORBIDDEN, ApiResult.fail(ResultCode.FORBIDDEN), request, response);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResult<Void>> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException ex, HttpServletRequest request, HttpServletResponse response) {
        return jsonResponse(ApiResult.fail(ResultCode.METHOD_NOT_ALLOWED.getCode(), "不支持 " + ex.getMethod() + " 请求方式"), request, response);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResult<Void>> handleMaxUploadSize(
            MaxUploadSizeExceededException ex, HttpServletRequest request, HttpServletResponse response) {
        String limitText = (maxUploadFileSize == null || maxUploadFileSize.isBlank()) ? "配置上限" : maxUploadFileSize;
        return jsonResponse(ApiResult.fail(ResultCode.BAD_REQUEST.getCode(),
                "上传文件体积超出系统最大限制（" + limitText + "）"), request, response);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResult<Void>> handleNotFound(
            NoResourceFoundException ex, HttpServletRequest request, HttpServletResponse response) {
        return jsonResponse(ApiResult.fail(ResultCode.NOT_FOUND), request, response);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResult<Void>> handleUnexpectedException(
            Exception ex, HttpServletRequest request, HttpServletResponse response) {
        log.error("系统未预期异常 [URI={}]: {}", request.getRequestURI(), ex.getMessage(), ex);
        return jsonResponse(ApiResult.fail(ResultCode.INTERNAL_ERROR), request, response);
    }

    private String extractBindingErrorMessage(BindingResult bindingResult, String fallback) {
        if (bindingResult == null) {
            return fallback;
        }
        String msg = bindingResult.getAllErrors().stream()
                .map(ObjectError::getDefaultMessage)
                .filter(m -> m != null && !m.isBlank())
                .collect(Collectors.joining("；"));
        return msg.isBlank() ? fallback : msg;
    }

    /**
     * 清除流式/非 JSON 接口残留的媒体协商约束并统一以 JSON 返回；若响应已提交（如流式下载中断）则安全放弃二次写出
     */
    private ResponseEntity<ApiResult<Void>> jsonResponse(
            ApiResult<Void> body, HttpServletRequest request, HttpServletResponse response) {
        return jsonResponse(HttpStatus.OK, body, request, response);
    }

    private ResponseEntity<ApiResult<Void>> jsonResponse(
            HttpStatus status, ApiResult<Void> body, HttpServletRequest request, HttpServletResponse response) {
        if (response != null && response.isCommitted()) {
            return null;
        }
        if (request != null) {
            request.removeAttribute(HandlerMapping.PRODUCIBLE_MEDIA_TYPES_ATTRIBUTE);
        }
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .body(body);
    }
}
