package com.acjs.tpcm.system.controller;

import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.framework.audit.AuditLog;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.security.annotation.OpenApiAuth;
import com.acjs.tpcm.framework.security.manager.OpenApiContextHolder;
import com.acjs.tpcm.framework.sse.SseMessage;
import com.acjs.tpcm.framework.sse.SseSessionManager;
import com.acjs.tpcm.system.domain.dto.OpenNotifyPushDTO;
import com.acjs.tpcm.system.domain.entity.SysDictItem;
import com.acjs.tpcm.system.domain.entity.SysOperAudit;
import com.acjs.tpcm.system.service.SysAuditService;
import com.acjs.tpcm.system.service.SysDictService;
import jakarta.validation.Valid;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

/**
 * 第三方开放接口（HMAC-SM3 验签网关）控制器
 */
@RestController
@RequestMapping("/open/gateway")
public class OpenGatewayController {

    private final SysDictService dictService;
    private final SysAuditService auditService;
    private final RedisUtils redisUtils;
    private final SseSessionManager sseSessionManager;

    public OpenGatewayController(
            SysDictService dictService,
            SysAuditService auditService,
            RedisUtils redisUtils,
            SseSessionManager sseSessionManager) {
        this.dictService = dictService;
        this.auditService = auditService;
        this.redisUtils = redisUtils;
        this.sseSessionManager = sseSessionManager;
    }

    @OpenApiAuth(value = "open:dict:read", desc = "按字典编码查询启用态字典项列表")
    @GetMapping("/dicts/{dictCode}")
    public ApiResult<List<SysDictItem>> getDictItems(@PathVariable("dictCode") String dictCode) {
        return ApiResult.ok(dictService.listEnabledItemsByCode(dictCode));
    }

    @OpenApiAuth(desc = "查询当前第三方应用自身接入档案（仅需验签通过）")
    @GetMapping("/partner-profile")
    public ApiResult<Map<String, Object>> getPartnerProfile() {
        var caller = OpenApiContextHolder.get();
        return ApiResult.ok(Map.of(
                "appId", caller.appId(),
                "appKey", caller.appKey(),
                "appName", caller.appName()));
    }

    @OpenApiAuth(value = "open:notify:push", desc = "向在线管理端推送右下角 SSE 实时消息通知")
    @AuditLog(module = "开放网关", action = "OPENAPI")
    @PostMapping("/push-notify")
    public ApiResult<Map<String, Object>> pushNotify(@Valid @RequestBody OpenNotifyPushDTO dto) {
        String lockKey = "tpcm:open:biz:" + OpenApiContextHolder.getAppKey() + ":" + dto.getExternalBizId().trim();
        if (!redisUtils.setIfAbsent(lockKey, "1", Duration.ofHours(24))) {
            throw new BizException(ResultCode.IDEMPOTENT_REJECT, "外部单号已消费: " + dto.getExternalBizId());
        }
        int reached = sseSessionManager.broadcast(
                SseMessage.cornerNotify(dto.getLevel(), dto.getTitle(), dto.getContent(), false, null, null));
        return ApiResult.ok(Map.of(
                "externalBizId", dto.getExternalBizId(),
                "deliveredClients", reached));
    }

    @OpenApiAuth(value = "open:audit:pull", desc = "按时间与游标增量拉取系统操作审计日志")
    @GetMapping("/audits-cursor")
    public ApiResult<Map<String, Object>> pullAuditCursor(
            @RequestParam(value = "afterTime", required = false) @DateTimeFormat(pattern = "yyyy-MM-dd HH:mm:ss") LocalDateTime afterTime,
            @RequestParam(value = "lastId", defaultValue = "0") Long lastId,
            @RequestParam(value = "limit", defaultValue = "50") int limit) {
        long safeLastId = (lastId == null || lastId < 0L) ? 0L : lastId;
        List<SysOperAudit> rows = auditService.pullIncrementalAfterCursor(afterTime, safeLastId, limit);
        Long nextCursor = rows.isEmpty() ? safeLastId : rows.get(rows.size() - 1).getId();
        return ApiResult.ok(Map.of("records", rows, "nextCursorId", nextCursor));
    }
}
