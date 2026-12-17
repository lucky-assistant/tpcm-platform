package com.acjs.tpcm.framework.audit;

import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.common.utils.IpUtils;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.framework.security.manager.OpenApiContextHolder;
import com.acjs.tpcm.framework.security.manager.SecurityContextUtils;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.aspectj.lang.ProceedingJoinPoint;
import org.aspectj.lang.annotation.Around;
import org.aspectj.lang.annotation.Aspect;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.validation.BindingResult;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;

import java.io.InputStream;
import java.io.OutputStream;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * 操作安全审计日志切面（仅标注在写操作与敏感操作上，异步事件解耦入库，严禁滥记普通查询接口）
 * <p>
 * 核心细节：
 * 1. 使用 {@link System#nanoTime()} 单调时钟精确测算接口执行耗时（毫秒）；
 * 2. 自动对请求参数 JSON 中的敏感字段（password / cipher / secret / token / salt）进行正则掩码脱敏，防止明文或密钥泄露至审计表；
 * 3. 同时识别前端登录用户与第三方 {@code OpenAPI} 调用方身份。
 * </p>
 */
@Aspect
@Component
public class AuditLogAspect {

    private static final Logger log = LoggerFactory.getLogger(AuditLogAspect.class);

    /**
     * 匹配 JSON 字符串值中的转义双引号（例如密码包含 \"），避免半截泄漏明文
     */
    private static final Pattern SENSITIVE_JSON_FIELD_PATTERN = Pattern.compile(
            "\"([^\"]*(?:password|pwd|secret|token|salt|cipher)[^\"]*)\"\\s*:\\s*\"(?:\\\\.|[^\"\\\\])*\"",
            Pattern.CASE_INSENSITIVE);

    private final ApplicationEventPublisher eventPublisher;

    public AuditLogAspect(ApplicationEventPublisher eventPublisher) {
        this.eventPublisher = eventPublisher;
    }

    @Around("@annotation(auditLog)")
    public Object aroundAudit(ProceedingJoinPoint joinPoint, AuditLog auditLog) throws Throwable {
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
            publishAuditSafely(joinPoint, auditLog, status, costMs, errorSummary);
        }
    }

    private void publishAuditSafely(ProceedingJoinPoint joinPoint, AuditLog auditLog,
                                    int status, long costMs, String errorSummary) {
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

            String maskedParams = buildMaskedParams(joinPoint.getArgs());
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
            // 审计组装异常绝不能影响主业务返回，但需留痕排查
            log.warn("操作审计事件发布异常 [method={}]: {}", joinPoint.getSignature().getName(), ex.getMessage());
        }
    }

    private String buildMaskedParams(Object[] args) {
        if (args == null || args.length == 0) {
            return "";
        }
        List<Object> safeArgs = new ArrayList<>();
        for (Object arg : args) {
            if (arg == null || arg instanceof HttpServletRequest || arg instanceof HttpServletResponse
                    || arg instanceof BindingResult || arg instanceof InputStream || arg instanceof OutputStream) {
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
            safeArgs.add(arg);
        }
        String rawJson;
        try {
            rawJson = JsonUtils.toJson(safeArgs);
        } catch (Exception ex) {
            log.warn("审计入参序列化失败，已降级为摘要占位: {}", ex.getMessage());
            return "[unserializable-args]";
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
