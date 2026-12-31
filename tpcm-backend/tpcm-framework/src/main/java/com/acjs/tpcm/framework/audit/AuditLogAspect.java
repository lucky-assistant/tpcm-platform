package com.acjs.tpcm.framework.audit;

import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.common.utils.IpUtils;
import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.framework.security.manager.OpenApiContextHolder;
import com.acjs.tpcm.framework.security.manager.SecurityContextUtils;
import com.acjs.tpcm.framework.security.model.LoginUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.validation.BindingResult;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.io.OutputStream;
import java.io.Reader;
import java.io.Writer;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * 操作安全审计日志切面（仅标注在写操作与敏感操作上，异步事件解耦入库）。
 * <p>
 * 核心机制：
 * 1. 使用 {@link System#nanoTime()} 单调时钟精确测算耗时；
 * 2. 自动对 JSON 入参中敏感字段（password/pwd/secret/token/salt/cipher/privateKey/cert/license/appSecret 等）掩码脱敏；
 * 3. 上传/下载接口兜底：跳过 Servlet/流/Reader/Writer/Resource，{@code MultipartFile} 与 {@code byte[]} 仅记元数据占位；
 * 4. 融合 {@link AuditContext} 提供的可读对象摘要（解决删除接口仅剩孤立 ID 的回溯痛点），并在 {@code finally} 中强制清理。
 * </p>
 */
@Aspect
@Component
public class AuditLogAspect {

    private static final Logger log = LoggerFactory.getLogger(AuditLogAspect.class);

    private static final Pattern SENSITIVE_JSON_FIELD_PATTERN = Pattern.compile(
            "\"([^\"]*(?:password|pwd|secret|token|salt|cipher|private_?key|cert|license|app_?secret)[^\"]*)\"\\s*:\\s*\"(?:\\\\.|[^\"\\\\])*\"",
            Pattern.CASE_INSENSITIVE);

    private final ApplicationEventPublisher eventPublisher;

    public AuditLogAspect(ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    @Around("@annotation(auditLog)")
    public Object aroundAudit(ProceedingJoinPoint joinPoint, AuditLog auditLog) throws Throwable {
        AuditContext.clear();
        long startNano = System.nanoTime();
        int status = 1;
        String errorSummary = null;
        try {
            return joinPoint.proceed();
        } catch (Throwable ex) {
            status = 0;
            errorSummary = ex.getMessage() == null ? ex.getClass().getSimpleName() : truncate(ex.getMessage(), 500);
            throw ex;
        } finally {
            long costMs = (System.nanoTime() - startNano) / 1_000_000L;
            String summary = AuditContext.getSummary();
            AuditContext.clear();
            publishAuditSafely(joinPoint, auditLog, status, costMs, errorSummary, summary);
        }
    }

    private void publishAuditSafely(ProceedingJoinPoint joinPoint, AuditLog auditLog,
                                    int status, long costMs, String errorSummary, String operationSummary) {
        try {
            ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            String method = attrs != null ? attrs.getRequest().getMethod() : "INTERNAL";
            String uri = attrs != null ? attrs.getRequest().getRequestURI() : joinPoint.getSignature().getName();
            String clientIp = attrs != null
                    ? IpUtils.extractClientIp(attrs.getRequest()::getHeader, attrs.getRequest().getRemoteAddr())
                    : "127.0.0.1";

            Long operUserId = null;
            String operUserName = "anonymous";
            LoginUser loginUser = SecurityContextUtils.getLoginUser();
            if (loginUser != null) {
                operUserId = loginUser.getUserId();
                operUserName = loginUser.getUserAccount() + "(" + loginUser.getUserName() + ")";
            } else if (OpenApiContextHolder.get() != null) {
                var caller = OpenApiContextHolder.get();
                operUserName = "[第三方应用]" + caller.appName() + "(" + caller.appKey() + ")";
            }

            String maskedParams = buildMaskedParams(joinPoint.getArgs(), operationSummary);
            String traceId = MDC.get(ApiResult.TRACE_ID_KEY);

            eventPublisher.publishEvent(new OperAuditEvent(
                    traceId,
                    auditLog.module(),
                    auditLog.action(),
                    method,
                    uri,
                    operUserId,
                    operUserName,
                    clientIp,
                    maskedParams,
                    status,
                    costMs,
                    errorSummary,
                    LocalDateTime.now()));
        } catch (Exception ex) {
            log.warn("操作审计事件发布异常 [method={}]: {}", joinPoint.getSignature().getName(), ex.getMessage());
        }
    }

    private String buildMaskedParams(Object[] args, String operationSummary) {
        List<Object> safeArgs = new ArrayList<>();
        if (args != null) {
            for (Object arg : args) {
                if (arg == null || arg instanceof HttpServletRequest || arg instanceof HttpServletResponse
                        || arg instanceof BindingResult || arg instanceof InputStream || arg instanceof OutputStream
                        || arg instanceof Reader || arg instanceof Writer) {
                    continue;
                }
                if (arg instanceof MultipartFile file) {
                    safeArgs.add("[UploadFile:" + file.getOriginalFilename() + ", size=" + file.getSize() + "]");
                    continue;
                }
                if (arg instanceof MultipartFile[] files) {
                    safeArgs.add("[UploadFiles:count=" + files.length + "]");
                    continue;
                }
                if (arg instanceof byte[] bytes) {
                    safeArgs.add("[BinaryData:size=" + bytes.length + "]");
                    continue;
                }
                if (arg instanceof Resource resource) {
                    safeArgs.add("[Resource:" + resource.getFilename() + "]");
                    continue;
                }
                safeArgs.add(arg);
            }
        }

        Object payload;
        if (operationSummary != null && !operationSummary.isBlank()) {
            Map<String, Object> wrapped = new LinkedHashMap<>();
            wrapped.put("operationSummary", operationSummary);
            if (!safeArgs.isEmpty()) {
                wrapped.put("requestArgs", safeArgs);
            }
            payload = wrapped;
        } else if (safeArgs.isEmpty()) {
            return "";
        } else {
            payload = safeArgs;
        }

        String rawJson;
        try {
            rawJson = JsonUtils.toWebSafeJson(payload);
        } catch (Exception ex) {
            log.warn("审计入参序列化失败，已降级为摘要占位: {}", ex.getMessage());
            return operationSummary == null ? "[unserializable-args]" : truncate(operationSummary, 500);
        }
        if (rawJson == null) {
            return "";
        }
        String masked = SENSITIVE_JSON_FIELD_PATTERN.matcher(rawJson).replaceAll("\"$1\":\"******\"");
        return truncate(masked, 2000);
    }

    private String truncate(String s, int maxLen) {
        return (s != null && s.length() > maxLen) ? s.substring(0, maxLen) + "..." : s;
    }
}
