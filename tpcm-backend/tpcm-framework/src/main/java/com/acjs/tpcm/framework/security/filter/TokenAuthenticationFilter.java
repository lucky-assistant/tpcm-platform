package com.acjs.tpcm.framework.security.filter;
import com.acjs.tpcm.framework.security.manager.AnonymousUrlRegistry;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.framework.security.spi.PlatformLicenseGuard;
import com.acjs.tpcm.framework.security.spi.PlatformLicenseGuard.LicenseState;

import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.common.model.ApiResult;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.function.Supplier;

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

    /**
     * 当处于平台授权受限态（INVALID / READ_ONLY）时允许访问的最小基础接口集合（ServletPath 不含 context-path /tpcm）
     */
    private static final Set<String> LICENSE_RESTRICTED_ALLOWED_PATHS = Set.of(
            "/auth/me",
            "/auth/logout",
            "/auth/public-key",
            "/sse/connect"
    );

    /**
     * 授权宽限只读期放行的安全只读 HTTP 方法
     */
    private static final Set<String> READ_ONLY_HTTP_METHODS = Set.of("GET", "HEAD", "OPTIONS");

    private final TokenSessionManager tokenSessionManager;
    private final AnonymousUrlRegistry anonymousUrlRegistry;
    private final Supplier<PlatformLicenseGuard> licenseGuardSupplier;

    public TokenAuthenticationFilter(
            TokenSessionManager tokenSessionManager,
            AnonymousUrlRegistry anonymousUrlRegistry) {
        this(tokenSessionManager, anonymousUrlRegistry, () -> null);
    }

    public TokenAuthenticationFilter(
            TokenSessionManager tokenSessionManager,
            AnonymousUrlRegistry anonymousUrlRegistry,
            PlatformLicenseGuard licenseGuard) {
        this(tokenSessionManager, anonymousUrlRegistry, () -> licenseGuard);
    }

    public TokenAuthenticationFilter(
            TokenSessionManager tokenSessionManager,
            AnonymousUrlRegistry anonymousUrlRegistry,
            ObjectProvider<PlatformLicenseGuard> licenseGuardProvider) {
        this(tokenSessionManager, anonymousUrlRegistry,
                licenseGuardProvider == null ? () -> null : licenseGuardProvider::getIfAvailable);
    }

    private TokenAuthenticationFilter(
            TokenSessionManager tokenSessionManager,
            AnonymousUrlRegistry anonymousUrlRegistry,
            Supplier<PlatformLicenseGuard> licenseGuardSupplier) {
        this.tokenSessionManager = tokenSessionManager;
        this.anonymousUrlRegistry = anonymousUrlRegistry;
        this.licenseGuardSupplier = licenseGuardSupplier;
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
                // 平台授权状态前置硬拦截（先于口令周期检查；无 PlatformLicenseGuard 实现 Bean 时默认全放行）
                PlatformLicenseGuard licenseGuard = licenseGuardSupplier.get();
                if (licenseGuard != null) {
                    LicenseState rawState = licenseGuard.getLicenseState();
                    LicenseState state = rawState == null ? LicenseState.VALID : rawState;
                    if (state == LicenseState.INVALID
                            && !isAllowedDuringLicenseRestriction(request, servletPath, licenseGuard)) {
                        writeForbiddenJson(response, ResultCode.LICENSE_INVALID);
                        return;
                    }
                    if (state == LicenseState.READ_ONLY
                            && !isReadOnlyMethod(request.getMethod())
                            && !isAllowedDuringLicenseRestriction(request, servletPath, licenseGuard)) {
                        writeForbiddenJson(response, ResultCode.LICENSE_READ_ONLY);
                        return;
                    }
                }

                // 口令周期过期或首次登录强制改密硬拦截（同时放行公开匿名接口避免阻断登录/验证码/健康探针）
                if (loginUser.isPasswordChangeRequired() && !isAllowedDuringPasswordReset(request, servletPath)) {
                    writeForbiddenJson(response, ResultCode.PASSWORD_EXPIRED);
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

    private boolean isAllowedDuringLicenseRestriction(
            HttpServletRequest request, String servletPath, PlatformLicenseGuard licenseGuard) {
        if (servletPath == null) {
            return false;
        }
        if (LICENSE_RESTRICTED_ALLOWED_PATHS.contains(servletPath)) {
            return true;
        }
        String method = request.getMethod();
        if (anonymousUrlRegistry != null && anonymousUrlRegistry.isAnonymousAllowed(servletPath, method)) {
            return true;
        }
        return licenseGuard.isPathAllowedWhenRestricted(servletPath, method);
    }

    private boolean isReadOnlyMethod(String method) {
        return method != null && READ_ONLY_HTTP_METHODS.contains(method.toUpperCase());
    }

    private void writeForbiddenJson(HttpServletResponse response, ResultCode resultCode) throws IOException {
        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(JsonUtils.toWebSafeJson(ApiResult.fail(resultCode)));
    }
}
