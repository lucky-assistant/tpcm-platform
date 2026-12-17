package com.acjs.tpcm.framework.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

import java.util.List;

/**
 * 全局跨域资源共享（CORS）策略配置
 * <p>
 * 严格遵循“默认拒绝、显式白名单放行”原则：
 * 1. 开发环境（application-dev.yml）显式配置本地调试源白名单；
 * 2. 生产环境（application-prod.yml）通过 Nginx 同域反代时 {@code allowed-origins} 留空，不注入宽泛跨域头；
 *    若确需跨域名部署，必须在生产配置中声明精确域名白名单（严禁使用 {@code *}）。
 * </p>
 */
@Configuration
public class CorsConfig {

    private final TpcmProperties properties;

    public CorsConfig(TpcmProperties properties) {
        this.properties = properties;
    }

    @Bean
    public CorsFilter corsFilter() {
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        List<String> origins = properties.getSecurity().getAllowedOrigins();
        if (origins != null && !origins.isEmpty()) {
            CorsConfiguration config = new CorsConfiguration();
            origins.forEach(config::addAllowedOriginPattern);
            config.setAllowCredentials(true);
            config.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "PATCH", "OPTIONS"));
            config.addAllowedHeader("*");
            config.addExposedHeader("Content-Disposition");
            config.addExposedHeader("X-Trace-Id");
            config.setMaxAge(3600L);
            source.registerCorsConfiguration("/**", config);
        }
        return new CorsFilter(source);
    }
}
