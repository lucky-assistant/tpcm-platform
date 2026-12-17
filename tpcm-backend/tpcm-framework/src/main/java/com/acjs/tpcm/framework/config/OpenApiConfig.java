package com.acjs.tpcm.framework.config;

import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.info.Info;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 开发期在线 OpenAPI / Swagger 接口文档配置
 * <p>
 * 仅在 {@code springdoc.api-docs.enabled=true} 时生效，生产环境默认强制关闭。
 * </p>
 */
@Configuration
public class OpenApiConfig {

    @Bean
    @ConditionalOnProperty(prefix = "springdoc.api-docs", name = "enabled", havingValue = "true")
    public OpenAPI tpcmOpenAPI() {
        return new OpenAPI().info(new Info()
                .title("可信管理平台 API 文档")
                .version("1.0.0")
                .description("仅限开发联调环境开放，生产环境默认强制关闭。"));
    }
}
