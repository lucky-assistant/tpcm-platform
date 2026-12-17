package com.acjs.tpcm.framework.security.manager;

import java.time.LocalDateTime;
import java.util.Set;

/**
 * 第三方应用凭证查询解耦 SPI 接口（由 tpcm-system 模块的 SysOpenAppService 实现）
 */
public interface OpenApiAppVerifier {

    /**
     * 第三方应用凭证核心校验数据快照
     */
    record OpenAppSnapshot(
            Long id,
            String appKey,
            String appName,
            String plainAppSecret,
            String ipWhitelist,
            Set<String> allowedScopes,
            Integer rateLimitQps,
            LocalDateTime expireTime,
            boolean enabled
    ) {
    }

    /**
     * 根据公开的 AppKey 查询解密后的第三方应用校验快照（不存在返回 null）
     */
    OpenAppSnapshot loadByAppKey(String appKey);
}
