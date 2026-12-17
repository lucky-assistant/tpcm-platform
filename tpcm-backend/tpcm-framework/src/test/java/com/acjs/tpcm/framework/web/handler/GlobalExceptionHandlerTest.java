package com.acjs.tpcm.framework.web.handler;

import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.common.model.ApiResult;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.validation.ObjectError;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link GlobalExceptionHandler} 单元测试（403 状态码对齐、上传上限动态配置与校验错误拼接防 null）
 */
class GlobalExceptionHandlerTest {

    @Test
    void shouldReturnHttp403ForAccessDeniedAndRespectConfiguredUploadLimit() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        ReflectionTestUtils.setField(handler, "maxUploadFileSize", "256MB");

        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/system/users");
        MockHttpServletResponse resp = new MockHttpServletResponse();

        ResponseEntity<ApiResult<Void>> denied = handler.handleAccessDenied(
                new AccessDeniedException("denied"), req, resp);
        assertNotNull(denied);
        assertEquals(HttpStatus.FORBIDDEN, denied.getStatusCode());
        assertNotNull(denied.getBody());
        assertEquals(ResultCode.FORBIDDEN.getCode(), denied.getBody().getCode());

        ResponseEntity<ApiResult<Void>> oversized = handler.handleMaxUploadSize(
                new MaxUploadSizeExceededException(1024L), req, resp);
        assertNotNull(oversized);
        assertNotNull(oversized.getBody());
        assertTrue(oversized.getBody().getMessage().contains("256MB"));
        assertFalse(oversized.getBody().getMessage().contains("50MB"));
    }

    @Test
    void shouldIncludeClassLevelObjectErrorAndSkipNullMessagesOnBindException() {
        GlobalExceptionHandler handler = new GlobalExceptionHandler();
        BeanPropertyBindingResult binding = new BeanPropertyBindingResult(new Object(), "dto");
        binding.addError(new FieldError("dto", "a", null, false, null, null, null));
        binding.addError(new ObjectError("dto", "跨字段校验不通过"));
        binding.addError(new FieldError("dto", "b", "字段B不能为空"));

        ResponseEntity<ApiResult<Void>> res = handler.handleBindException(
                new BindException(binding), new MockHttpServletRequest(), new MockHttpServletResponse());
        assertNotNull(res);
        assertNotNull(res.getBody());
        String msg = res.getBody().getMessage();
        assertFalse(msg.contains("null"), "不应拼接出字面量 null");
        assertTrue(msg.contains("跨字段校验不通过"), "应保留类级校验错误");
        assertTrue(msg.contains("字段B不能为空"));
    }
}
