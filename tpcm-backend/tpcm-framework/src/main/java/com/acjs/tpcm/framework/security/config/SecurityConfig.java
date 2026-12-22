package com.acjs.tpcm.framework.security.config;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.security.annotation.AnonymousAccess;
import com.acjs.tpcm.framework.security.filter.OpenApiAuthFilter;
import com.acjs.tpcm.framework.security.filter.TokenAuthenticationFilter;
import com.acjs.tpcm.framework.security.manager.AnonymousUrlRegistry;
import com.acjs.tpcm.framework.security.manager.OpenApiAppVerifier;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import com.acjs.tpcm.framework.security.spi.PlatformLicenseGuard;

import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.common.model.ApiResult;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.nio.charset.StandardCharsets;

/**
 * Spring Security 全局无状态安全防线核心配置
 * <p>
 * 架构要点：
 * 1. 完全禁用 Cookie/Session（{@link SessionCreationPolicy#STATELESS}），仅接受请求头 {@code Authorization} 令牌，天然免疫传统基于 Cookie 的跨站请求伪造（CSRF）；
 * 2. 动态联动 {@link AnonymousUrlRegistry}，凡贴了 {@link AnonymousAccess} 的接口自动免登录放行；
 * 3. 在安全过滤链内部显式实例化并串联 {@link OpenApiAuthFilter} 与 {@link TokenAuthenticationFilter}，避免被 Servlet 容器重复自动注册；
 * 4. 统一接管未认证（401）与无权限（403）的 JSON 标准化输出。
 * </p>
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final AnonymousUrlRegistry anonymousUrlRegistry;
    private final RedisUtils redisUtils;
    private final ObjectProvider<OpenApiAppVerifier> openApiAppVerifierProvider;
    private final ObjectProvider<RequestMappingHandlerMapping> mappingProvider;
    private final TokenSessionManager tokenSessionManager;
    private final ObjectProvider<PlatformLicenseGuard> platformLicenseGuardProvider;

    public SecurityConfig(
            AnonymousUrlRegistry anonymousUrlRegistry,
            RedisUtils redisUtils,
            ObjectProvider<OpenApiAppVerifier> openApiAppVerifierProvider,
            ObjectProvider<RequestMappingHandlerMapping> mappingProvider,
            TokenSessionManager tokenSessionManager,
            ObjectProvider<PlatformLicenseGuard> platformLicenseGuardProvider) {
        this.anonymousUrlRegistry = anonymousUrlRegistry;
        this.redisUtils = redisUtils;
        this.openApiAppVerifierProvider = openApiAppVerifierProvider;
        this.mappingProvider = mappingProvider;
        this.tokenSessionManager = tokenSessionManager;
        this.platformLicenseGuardProvider = platformLicenseGuardProvider;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        OpenApiAuthFilter openApiAuthFilter = new OpenApiAuthFilter(
                redisUtils, openApiAppVerifierProvider, mappingProvider);
        TokenAuthenticationFilter tokenAuthenticationFilter =
                new TokenAuthenticationFilter(tokenSessionManager, anonymousUrlRegistry, platformLicenseGuardProvider);

        http
                // 前后端分离纯 Header Token 鉴权，禁用基于 Cookie 的 CSRF、表单登录与 HTTP Basic
                .csrf(AbstractHttpConfigurer::disable)
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .cors(Customizer.withDefaults())
                // 无状态会话策略：绝不创建 HttpSession
                .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                // 安全响应头：防点击劫持（默认允许同源 iframe）与禁用 MIME 嗅探
                .headers(headers -> headers
                        .frameOptions(HeadersConfigurer.FrameOptionsConfig::sameOrigin)
                        .contentTypeOptions(Customizer.withDefaults()))
                // 路由访问控制策略
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.OPTIONS, "/**").permitAll()
                        // 开发环境 Swagger / OpenAPI 静态路径（生产环境由 springdoc.api-docs.enabled=false 彻底关闭）
                        .requestMatchers("/v3/api-docs/**", "/swagger-ui/**", "/swagger-ui.html").permitAll()
                        // 动态匹配所有标注了 @AnonymousAccess 注解或 yml 白名单的路由，其余全部要求认证通过
                        .anyRequest().access((authentication, context) -> {
                            String servletPath = context.getRequest().getServletPath();
                            String method = context.getRequest().getMethod();
                            if (anonymousUrlRegistry.isAnonymousAllowed(servletPath, method)) {
                                return new AuthorizationDecision(true);
                            }
                            var authObj = authentication.get();
                            boolean authenticated = authObj != null && authObj.isAuthenticated()
                                    && !"anonymousUser".equals(authObj.getPrincipal());
                            return new AuthorizationDecision(authenticated);
                        }))
                // 统一 401 未登录与 403 无权限 JSON 响应格式
                .exceptionHandling(ex -> ex
                        .authenticationEntryPoint((request, response, authException) -> {
                            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.getWriter().write(JsonUtils.toWebSafeJson(ApiResult.fail(ResultCode.UNAUTHORIZED)));
                        })
                        .accessDeniedHandler((request, response, accessDeniedException) -> {
                            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                            response.getWriter().write(JsonUtils.toWebSafeJson(ApiResult.fail(ResultCode.FORBIDDEN)));
                        }))
                // 注册过滤器顺序：OpenAPI 验签 -> 前端单 Token 鉴权 -> Spring Security 默认拦截
                .addFilterBefore(openApiAuthFilter, UsernamePasswordAuthenticationFilter.class)
                .addFilterBefore(tokenAuthenticationFilter, UsernamePasswordAuthenticationFilter.class);

        return http.build();
    }
}
