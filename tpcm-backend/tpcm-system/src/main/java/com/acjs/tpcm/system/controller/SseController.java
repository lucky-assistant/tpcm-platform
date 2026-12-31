package com.acjs.tpcm.system.controller;

import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.framework.web.annotation.RateLimit;
import com.acjs.tpcm.framework.security.annotation.AnonymousAccess;
import com.acjs.tpcm.framework.security.manager.SecurityContextUtils;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.framework.sse.SseMessage;
import com.acjs.tpcm.framework.sse.SseSessionManager;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 服务端实时消息推送（SSE）连接接入与连通性测试控制器
 * <p>
 * 建连仅允许通过 {@code Authorization: Bearer <token>} 请求头认证，严禁在 URL 中携带明文 Token。
 * </p>
 */
@RestController
@RequestMapping("/sse")
public class SseController {

    private static final Set<String> ALLOWED_LEVELS = Set.of("info", "success", "warning", "danger");

    private final SseSessionManager sseSessionManager;

    public SseController(SseSessionManager sseSessionManager) {
        this.sseSessionManager = sseSessionManager;
    }

    @AnonymousAccess
    @GetMapping(value = "/connect", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter connect(HttpServletResponse response) throws IOException {
        LoginUser principal = SecurityContextUtils.getLoginUser();
        if (principal == null) {
            // 直接写回 HTTP 401 JSON，避免 produces=text/event-stream 媒体协商报 406 并让前端 SSE 客户端立即停止重连
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.getWriter().write(JsonUtils.toWebSafeJson(ApiResult.fail(ResultCode.UNAUTHORIZED)));
            response.flushBuffer();
            return null;
        }
        Set<String> perms = principal.isSuperAdmin()
                ? Set.of(LoginUser.ALL_PERMISSION_WILDCARD)
                : (principal.getPermCodes() == null ? Set.of() : principal.getPermCodes());
        return sseSessionManager.connect(principal.getUserId(), principal.getTokenId(), perms);
    }

    /**
     * 触发实时通知测试（用于验证 SSE 实时通道连通性；不绑定任何菜单权限码，仅要求已登录）
     */
    @RateLimit(limitType = RateLimit.LimitType.USER, maxRequests = 20, windowSeconds = 60)
    @PostMapping("/test-notify")
    public ApiResult<Map<String, Object>> testNotify(@RequestBody(required = false) SseTestNotifyRequest req) {
        LoginUser principal = SecurityContextUtils.getLoginUser();
        if (principal == null) {
            return ApiResult.fail(ResultCode.UNAUTHORIZED);
        }

        String rawLevel = req != null && req.level() != null ? req.level().trim().toLowerCase() : "info";
        String level = ALLOWED_LEVELS.contains(rawLevel) ? rawLevel : "info";
        String title = (req != null && req.title() != null && !req.title().isBlank())
                ? truncate(req.title().trim(), 80)
                : "实时通知测试";
        String content = (req != null && req.content() != null && !req.content().isBlank())
                ? truncate(req.content().trim(), 300)
                : "SSE 实时消息通道连通正常。";
        boolean broadcast = req != null && req.broadcast();
        boolean sticky = req != null && req.sticky();

        SseMessage msg = SseMessage.cornerNotify(level, title, content, sticky, null, null);
        Map<String, Object> result = new LinkedHashMap<>();
        if (broadcast) {
            if (!principal.isSuperAdmin() && !principal.isSysAdmin()) {
                throw new BizException("仅超级管理员或系统管理员可发起全站广播测试，请切换为仅推送当前账号");
            }
            int sent = sseSessionManager.broadcast(msg);
            result.put("mode", "broadcast");
            result.put("sentCount", sent);
        } else {
            sseSessionManager.sendToUser(principal.getUserId(), msg);
            result.put("mode", "self");
            result.put("sentCount", 1);
        }
        result.put("activeConnections", sseSessionManager.getActiveConnectionCount());
        return ApiResult.ok(result);
    }

    private static String truncate(String s, int maxLen) {
        return s.length() <= maxLen ? s : s.substring(0, maxLen);
    }

    public record SseTestNotifyRequest(
            String level,
            String title,
            String content,
            boolean broadcast,
            boolean sticky
    ) {
    }
}
