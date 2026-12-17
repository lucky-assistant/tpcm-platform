package com.acjs.tpcm.framework.security.filter;
import com.acjs.tpcm.framework.security.annotation.OpenApiAuth;
import com.acjs.tpcm.framework.security.manager.OpenApiAppVerifier;
import com.acjs.tpcm.framework.security.manager.OpenApiContextHolder;

import com.acjs.tpcm.common.crypto.OpenApiSignUtils;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.common.utils.IpUtils;
import com.acjs.tpcm.framework.cache.RedisUtils;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.util.AntPathMatcher;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.mvc.method.RequestMappingInfo;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 第三方外部系统调用（OpenAPI）六步安全验签过滤器
 * <p>
 * 仅拦截标注了 {@link OpenApiAuth} 的路由（首次请求惰性缓存全部 @OpenApiAuth 路径规则，非开放接口直接放行），按以下顺序执行：
 * 1. 核验 {@code X-App-Key} 是否存在、启用及未过有效期；
 * 2. 若配置了 {@code ip_whitelist}（选填），调用 {@link IpUtils#matchWhitelist} 核验来源 IP/CIDR；
 * 3. 核验 {@code X-Timestamp} 时间戳误差（±5分钟）；
 * 4. 包装非 multipart 请求体（含 chunked 的 POST/PUT/PATCH），使用 {@link OpenApiSignUtils#verify} 进行国密 {@code HMAC-SM3} 常量时间验签；
 * 5. 校验接口权限范围（Scope），并先原子写入一次性 {@code X-Nonce} 防重放（保留 12 分钟），再校验应用专属 QPS 限流（避免重放包消耗合法配额）；
 * 6. 将调用方身份注入 {@link OpenApiContextHolder} 与 Spring Security 上下文，请求结束后在 {@code finally} 中清理。
 * </p>
 */
public class OpenApiAuthFilter extends OncePerRequestFilter {

    private static final long MAX_TIME_SKEW_MS = 300_000L;
    private static final String NONCE_KEY_PREFIX = "tpcm:openapi:nonce:";
    private static final String QPS_KEY_PREFIX = "tpcm:openapi:qps:";

    private final RedisUtils redisUtils;
    private final ObjectProvider<OpenApiAppVerifier> verifierProvider;
    private final ObjectProvider<RequestMappingHandlerMapping> mappingProvider;
    private final AntPathMatcher pathMatcher = new AntPathMatcher();

    private volatile List<OpenApiRouteEntry> cachedRoutes;

    private record OpenApiRouteEntry(String pattern, Set<String> httpMethods, OpenApiAuth annotation) {
    }

    public OpenApiAuthFilter(
            RedisUtils redisUtils,
            ObjectProvider<OpenApiAppVerifier> verifierProvider,
            ObjectProvider<RequestMappingHandlerMapping> mappingProvider) {
        this.redisUtils = redisUtils;
        this.verifierProvider = verifierProvider;
        this.mappingProvider = mappingProvider;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        OpenApiAuth openApiAuth = resolveOpenApiAnnotation(request);
        if (openApiAuth == null) {
            filterChain.doFilter(request, response);
            return;
        }

        OpenApiAppVerifier verifier = verifierProvider.getIfAvailable();
        if (verifier == null) {
            writeReject(response, ResultCode.OPENAPI_AUTH_FAILED.getCode(), "OpenAPI 验证服务尚未就绪");
            return;
        }

        String appKey = request.getHeader(OpenApiSignUtils.HEADER_APP_KEY);
        String timestamp = request.getHeader(OpenApiSignUtils.HEADER_TIMESTAMP);
        String nonce = request.getHeader(OpenApiSignUtils.HEADER_NONCE);
        String signature = request.getHeader(OpenApiSignUtils.HEADER_SIGNATURE);

        if (isBlank(appKey) || isBlank(timestamp) || isBlank(nonce) || isBlank(signature)) {
            writeReject(response, ResultCode.OPENAPI_AUTH_FAILED.getCode(),
                    "缺少 OpenAPI 必填鉴权请求头 (X-App-Key / X-Timestamp / X-Nonce / X-Signature)");
            return;
        }

        // 第一步：检查应用凭证状态与有效期
        OpenApiAppVerifier.OpenAppSnapshot app = verifier.loadByAppKey(appKey.trim());
        if (app == null || !app.enabled()) {
            writeReject(response, ResultCode.OPENAPI_AUTH_FAILED.getCode(), "第三方 AppKey 不存在或已被停用");
            return;
        }
        if (app.expireTime() != null && LocalDateTime.now().isAfter(app.expireTime())) {
            writeReject(response, ResultCode.OPENAPI_AUTH_FAILED.getCode(), "第三方应用凭证已过有效期");
            return;
        }

        // 第二步：选填项 —— 校验来源 IP / CIDR 白名单（未配置则默认不限制）
        String clientIp = IpUtils.extractClientIp(request::getHeader, request.getRemoteAddr());
        if (!IpUtils.matchWhitelist(clientIp, app.ipWhitelist())) {
            writeReject(response, ResultCode.FORBIDDEN.getCode(), "来源 IP [" + clientIp + "] 不在该应用授权白名单内");
            return;
        }

        // 第三步：校验时间戳偏差（±5分钟）
        try {
            long reqTs = Long.parseLong(timestamp.trim());
            if (Math.abs(System.currentTimeMillis() - reqTs) > MAX_TIME_SKEW_MS) {
                writeReject(response, ResultCode.OPENAPI_AUTH_FAILED.getCode(), "请求时间戳偏差超过 5 分钟，拒绝处理");
                return;
            }
        } catch (NumberFormatException ex) {
            writeReject(response, ResultCode.OPENAPI_AUTH_FAILED.getCode(), "X-Timestamp 格式必须为毫秒时间戳");
            return;
        }

        // 第四步：包装非 multipart 请求体并先校验国密 HMAC-SM3 签名（纳入 QueryString，防参数篡改与验签前 QPS DoS）
        HttpServletRequest requestToUse = request;
        String fileSm3Header = request.getHeader(OpenApiSignUtils.HEADER_FILE_SM3);
        String contentType = request.getContentType();
        String lowerContentType = (contentType == null) ? "" : contentType.toLowerCase();
        boolean isMultipart = lowerContentType.startsWith("multipart/");
        String httpMethod = request.getMethod();
        boolean isBodyMethod = "POST".equalsIgnoreCase(httpMethod)
                || "PUT".equalsIgnoreCase(httpMethod)
                || "PATCH".equalsIgnoreCase(httpMethod);
        // 含 POST/PUT/PATCH 的 chunked 或非标准 Content-Type 请求体也必须纳入验签，避免通过省略 Content-Length/Content-Type 绕过请求体完整性校验
        boolean hasBodyPayload = !isMultipart && (request.getContentLengthLong() > 0
                || isBodyMethod
                || lowerContentType.contains("json")
                || lowerContentType.contains("x-www-form-urlencoded")
                || lowerContentType.startsWith("text/")
                || lowerContentType.contains("xml"));

        String bodyForSign = "";
        if (hasBodyPayload) {
            try {
                CachedBodyHttpServletRequest cachedRequest = (request instanceof CachedBodyHttpServletRequest c)
                        ? c : new CachedBodyHttpServletRequest(request);
                bodyForSign = cachedRequest.getCachedBodyString();
                requestToUse = cachedRequest;
            } catch (BizException ex) {
                writeReject(response, ResultCode.BAD_REQUEST.getCode(), ex.getMessage());
                return;
            }
        }

        String queryString = request.getQueryString();
        String requestTarget = (queryString != null && !queryString.isBlank())
                ? request.getRequestURI() + "?" + queryString
                : request.getRequestURI();

        boolean signOk;
        if (!hasBodyPayload && !isBlank(fileSm3Header)) {
            signOk = OpenApiSignUtils.verifyWithDigest(
                    app.appKey(), app.plainAppSecret(), timestamp, nonce,
                    request.getMethod(), requestTarget, fileSm3Header, signature);
        } else {
            signOk = OpenApiSignUtils.verify(
                    app.appKey(), app.plainAppSecret(), timestamp, nonce,
                    request.getMethod(), requestTarget, bodyForSign, signature);
        }
        if (!signOk) {
            writeReject(response, ResultCode.OPENAPI_AUTH_FAILED.getCode(), "第三方请求国密 HMAC-SM3 签名核验不通过");
            return;
        }

        // 第五步：验签通过后再校验接口权限范围 Scope、原子登记 X-Nonce 防重放，最后执行专属 QPS 限流
        // （Fail-Closed：perm_codes 为空时拒绝访问带 Scope 要求的接口；Nonce 置于 QPS 之前，避免重放包消耗合法应用的限流配额）
        String requiredScope = openApiAuth.value();
        if (!isBlank(requiredScope)) {
            Set<String> allowedScopes = app.allowedScopes();
            boolean authorized = allowedScopes != null && !allowedScopes.isEmpty()
                    && (allowedScopes.contains("*") || allowedScopes.contains(requiredScope));
            if (!authorized) {
                writeReject(response, ResultCode.FORBIDDEN.getCode(),
                        "该第三方凭证未获授权访问接口范围 [" + requiredScope + "]");
                return;
            }
        }

        // 保留 12 分钟 > 2 × ±5分钟偏差窗口，且位于验签通过之后，避免未认证伪造包污染 Redis
        String nonceKey = NONCE_KEY_PREFIX + app.appKey() + ":" + nonce.trim();
        if (!redisUtils.setIfAbsent(nonceKey, "1", Duration.ofMinutes(12))) {
            writeReject(response, ResultCode.OPENAPI_AUTH_FAILED.getCode(), "检测到重复的 X-Nonce 重放请求，已拦截");
            return;
        }

        if (app.rateLimitQps() != null && app.rateLimitQps() > 0) {
            long currentCount = redisUtils.incrementWithWindow(QPS_KEY_PREFIX + app.appKey(), Duration.ofSeconds(1));
            if (currentCount > app.rateLimitQps()) {
                writeReject(response, ResultCode.TOO_MANY_REQUESTS.getCode(),
                        "超出该第三方应用每秒请求上限 (" + app.rateLimitQps() + " QPS)");
                return;
            }
        }

        // 注入 OpenApiContextHolder 与 Spring Security 认证态，确保后续审计与数据归属隔离无缝衔接
        try {
            OpenApiContextHolder.set(new OpenApiContextHolder.OpenCallerInfo(app.id(), app.appKey(), app.appName()));
            Set<SimpleGrantedAuthority> authorities = (app.allowedScopes() == null) ? Set.of()
                    : app.allowedScopes().stream().map(SimpleGrantedAuthority::new).collect(Collectors.toSet());
            UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                    "[OpenAPI]" + app.appName() + "(" + app.appKey() + ")", null, authorities);
            SecurityContextHolder.getContext().setAuthentication(authentication);

            filterChain.doFilter(requestToUse, response);
        } finally {
            OpenApiContextHolder.clear();
        }
    }

    private OpenApiAuth resolveOpenApiAnnotation(HttpServletRequest request) {
        List<OpenApiRouteEntry> routes = getOrInitRoutes();
        if (routes.isEmpty()) {
            return null;
        }
        String path = request.getServletPath();
        String method = request.getMethod();
        List<OpenApiRouteEntry> matched = new ArrayList<>();
        for (OpenApiRouteEntry route : routes) {
            boolean methodMatch = route.httpMethods().isEmpty()
                    || (method != null && route.httpMethods().contains(method.toUpperCase()));
            if (methodMatch && pathMatcher.match(route.pattern(), path)) {
                matched.add(route);
            }
        }
        if (matched.isEmpty()) {
            return null;
        }
        if (matched.size() == 1) {
            return matched.get(0).annotation();
        }
        // 按 AntPathMatcher 最精确路由优先排序，避免通配符遮蔽静态路由
        var comparator = pathMatcher.getPatternComparator(path);
        matched.sort((a, b) -> comparator.compare(a.pattern(), b.pattern()));
        return matched.get(0).annotation();
    }

    private List<OpenApiRouteEntry> getOrInitRoutes() {
        List<OpenApiRouteEntry> local = cachedRoutes;
        if (local != null) {
            return local;
        }
        synchronized (this) {
            if (cachedRoutes != null) {
                return cachedRoutes;
            }
            RequestMappingHandlerMapping mapping = mappingProvider.getIfAvailable();
            if (mapping == null) {
                return Collections.emptyList();
            }
            List<OpenApiRouteEntry> entries = new ArrayList<>();
            for (Map.Entry<RequestMappingInfo, HandlerMethod> entry : mapping.getHandlerMethods().entrySet()) {
                HandlerMethod hm = entry.getValue();
                OpenApiAuth ann = AnnotationUtils.findAnnotation(hm.getMethod(), OpenApiAuth.class);
                if (ann == null) {
                    ann = AnnotationUtils.findAnnotation(hm.getBeanType(), OpenApiAuth.class);
                }
                if (ann == null) {
                    continue;
                }
                Set<String> patterns = entry.getKey().getPathPatternsCondition() != null
                        ? entry.getKey().getPathPatternsCondition().getPatternValues()
                        : Collections.emptySet();
                Set<String> methods = entry.getKey().getMethodsCondition().getMethods().stream()
                        .map(RequestMethod::name)
                        .collect(Collectors.toSet());
                for (String raw : patterns) {
                    entries.add(new OpenApiRouteEntry(raw.replaceAll("\\{[^/}]+}", "*"), methods, ann));
                }
            }
            cachedRoutes = List.copyOf(entries);
            return cachedRoutes;
        }
    }

    private void writeReject(HttpServletResponse response, int bizCode, String message) throws IOException {
        int httpStatus = switch (bizCode) {
            case 400 -> HttpServletResponse.SC_BAD_REQUEST;
            case 403 -> HttpServletResponse.SC_FORBIDDEN;
            case 429 -> 429;
            default -> HttpServletResponse.SC_UNAUTHORIZED;
        };
        response.setStatus(httpStatus);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(JsonUtils.toWebSafeJson(ApiResult.fail(bizCode, message)));
    }

    private boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
