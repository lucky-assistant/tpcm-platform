package com.acjs.tpcm.framework.security.filter;
import com.acjs.tpcm.framework.security.manager.AnonymousUrlRegistry;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import com.acjs.tpcm.framework.security.model.LoginUser;

import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.common.model.ApiResult;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * 前端用户单 Token 请求头认证过滤器（强制 {@code Authorization: Bearer <token>}，无 Cookie 会话）
 * <p>
 * 安全职责：
 * 1. 从请求头提取 Bearer Token，交由 {@link TokenSessionManager} 校验有效性并按需执行滑动空闲续期；
 * 2. 【口令安全闭环】：若检测到当前会话 {@code passwordChangeRequired == true}（首次登录/重置后/超出密码有效周期），
 *    仅放行修改个人密码、拉取当前人信息、登出与 SSE 通知接口，拦截其余一切业务接口并返回专属码 {@code 4011} 引导前端强制改密！
 * </p>
 */
public class TokenAuthenticationFilter extends OncePerRequestFilter {

    private static final String BEARER_PREFIX = "Bearer ";

    /** 前端后台自动轮询（如工作台定时刷新）携带此请求头，不触发空闲会话滑动续期 */
    public static final String BACKGROUND_POLL_HEADER = "X-Background-Poll";

    /**
     * 当处于“强制改密受限态”时允许访问的最小接口集合（ServletPath 不含 context-path /tpcm）
     */
    private static final Set<String> PASSWORD_RESET_ALLOWED_PATHS = Set.of(
            "/auth/change-password",
            "/auth/me",
            "/auth/logout",
            "/auth/public-key",
            "/sse/connect"
    );

    private final TokenSessionManager tokenSessionManager;
    private final AnonymousUrlRegistry anonymousUrlRegistry;

    public TokenAuthenticationFilter(
            TokenSessionManager tokenSessionManager,
            AnonymousUrlRegistry anonymousUrlRegistry) {
        this.tokenSessionManager = tokenSessionManager;
        this.anonymousUrlRegistry = anonymousUrlRegistry;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        // 若已由 OpenApiAuthFilter 完成第三方认证，直接跳过前端用户 Token 校验
        if (SecurityContextHolder.getContext().getAuthentication() != null) {
            filterChain.doFilter(request, response);
            return;
        }

        String token = extractBearerToken(request);
        if (token != null) {
            String servletPath = request.getServletPath();
            boolean isSseOrBackgroundPoll = (servletPath != null && servletPath.startsWith("/sse/"))
                    || "1".equals(request.getHeader(BACKGROUND_POLL_HEADER));
            LoginUser loginUser = tokenSessionManager.getAndRefreshSession(token, isSseOrBackgroundPoll);

            if (loginUser != null) {
                // 口令周期过期或首次登录强制改密硬拦截（同时放行公开匿名接口避免阻断登录/验证码/健康探针）
                if (loginUser.isPasswordChangeRequired() && !isAllowedDuringPasswordReset(request, servletPath)) {
                    response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                    response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    response.getWriter().write(JsonUtils.toWebSafeJson(
                            ApiResult.fail(ResultCode.PASSWORD_EXPIRED)));
                    return;
                }

                UsernamePasswordAuthenticationToken authToken =
                        new UsernamePasswordAuthenticationToken(loginUser, null, loginUser.getAuthorities());
                authToken.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                SecurityContextHolder.getContext().setAuthentication(authToken);
            }
        }

        filterChain.doFilter(request, response);
    }

    private String extractBearerToken(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header != null && header.startsWith(BEARER_PREFIX)) {
            String token = header.substring(BEARER_PREFIX.length()).trim();
            return token.isEmpty() ? null : token;
        }
        return null;
    }

    private boolean isAllowedDuringPasswordReset(HttpServletRequest request, String servletPath) {
        if (servletPath == null) {
            return false;
        }
        if (PASSWORD_RESET_ALLOWED_PATHS.contains(servletPath)) {
            return true;
        }
        return anonymousUrlRegistry != null
                && anonymousUrlRegistry.isAnonymousAllowed(servletPath, request.getMethod());
    }
}
