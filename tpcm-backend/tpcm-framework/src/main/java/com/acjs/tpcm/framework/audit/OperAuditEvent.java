package com.acjs.tpcm.framework.audit;

import java.time.LocalDateTime;

/**
 * 操作安全审计异步落库事件载荷（由业务模块事件监听器异步持久化至数据库）
 */
public record OperAuditEvent(
        String traceId,
        String moduleTitle,
        String actionType,
        String httpMethod,
        String requestUri,
        Long operUserId,
        String operUserName,
        String clientIp,
        String maskedRequestParam,
        int resultStatus,
        long costMillis,
        String errorMsg,
        LocalDateTime operTime
) {
}
