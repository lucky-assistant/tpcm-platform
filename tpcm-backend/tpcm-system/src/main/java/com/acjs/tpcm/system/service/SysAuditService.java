package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.common.model.PageResult;
import com.acjs.tpcm.common.utils.DateTimeUtils;
import com.acjs.tpcm.framework.audit.OperAuditEvent;
import com.acjs.tpcm.framework.excel.ExcelUtils;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager.SessionExpiredAuditEvent;
import com.acjs.tpcm.system.domain.dto.LoginAuditQueryDTO;
import com.acjs.tpcm.system.domain.dto.OperAuditQueryDTO;
import com.acjs.tpcm.system.domain.entity.SysLoginAudit;
import com.acjs.tpcm.system.domain.entity.SysOperAudit;
import com.acjs.tpcm.system.domain.vo.OperAuditExportVO;
import com.acjs.tpcm.system.mapper.SysLoginAuditMapper;
import com.acjs.tpcm.system.mapper.SysOperAuditMapper;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 操作行为审计与登录安全日志服务
 * <p>
 * 通过异步线程池持久化操作审计与登录安全事件，避免写审计日志拖慢业务主请求；
 * 导出操作审计报表时按数据字典 {@code sys_audit_action} 翻译动作类型中文名称。
 * </p>
 */
@Service
public class SysAuditService {

    private static final Logger secLog = LoggerFactory.getLogger("SECURITY_LOGGER");
    private static final String DICT_AUDIT_ACTION = "sys_audit_action";
    public static final int MAX_EXPORT_ROWS = 20_000;
    private static final int EXPORT_BATCH_SIZE = 2000;

    private final SysOperAuditMapper operAuditMapper;
    private final SysLoginAuditMapper loginAuditMapper;
    private final SysDictService dictService;

    public SysAuditService(
            SysOperAuditMapper operAuditMapper,
            SysLoginAuditMapper loginAuditMapper,
            SysDictService dictService) {
        this.operAuditMapper = operAuditMapper;
        this.loginAuditMapper = loginAuditMapper;
        this.dictService = dictService;
    }

    /**
     * 异步监听并持久化 {@code @AuditLog} 操作审计事件。
     */
    @Async
    @EventListener
    public void onOperAuditEvent(OperAuditEvent event) {
        SysOperAudit entity = new SysOperAudit();
        entity.setTraceId(truncate(event.traceId(), 64));
        entity.setModuleTitle(truncate(event.moduleTitle(), 64));
        entity.setActionType(truncate(event.actionType(), 32));
        entity.setHttpMethod(truncate(event.httpMethod(), 16));
        entity.setRequestUri(truncate(event.requestUri(), 255));
        entity.setOperUserId(event.operUserId());
        entity.setOperUserName(truncate(event.operUserName(), 200));
        entity.setClientIp(truncate(event.clientIp(), 64));
        entity.setRequestParam(event.maskedRequestParam());
        entity.setResultStatus(event.resultStatus());
        entity.setCostMillis(event.costMillis());
        entity.setErrorMsg(truncate(event.errorMsg(), 500));
        entity.setOperTime(event.operTime());
        operAuditMapper.insert(entity);
    }

    /**
     * 异步监听会话到期自动退登事件并记录至登录安全日志。
     */
    @Async
    @EventListener
    public void onSessionExpired(SessionExpiredAuditEvent event) {
        recordLoginAuditAsync(event.userAccount(), "SESSION_EXPIRED", event.loginIp(), "", 1, event.reason());
    }

    /**
     * 异步记录登录、登出、密码错误、账号锁定等安全日志，并同步输出至 {@code SECURITY_LOGGER}。
     */
    @Async
    public void recordLoginAuditAsync(String userAccount, String eventType, String clientIp,
                                      String userAgent, int resultStatus, String detailMsg) {
        String traceId = MDC.get(ApiResult.TRACE_ID_KEY);
        SysLoginAudit logEntity = new SysLoginAudit();
        logEntity.setTraceId(truncate(traceId, 64));
        logEntity.setUserAccount(truncate(userAccount == null ? "unknown" : userAccount, 64));
        logEntity.setEventType(truncate(eventType, 32));
        logEntity.setClientIp(truncate(clientIp, 64));
        logEntity.setUserAgent(truncate(userAgent, 450));
        logEntity.setResultStatus(resultStatus);
        logEntity.setDetailMsg(truncate(detailMsg, 500));
        logEntity.setEventTime(LocalDateTime.now());
        loginAuditMapper.insert(logEntity);

        secLog.info("[LOGIN-AUDIT] account={} | event={} | status={} | ip={} | msg={}",
                userAccount, eventType, resultStatus, clientIp, detailMsg);
    }

    /**
     * 分页检索操作审计日志（按操作时间与 ID 倒序）。
     */
    public PageResult<SysOperAudit> pageOperAudits(OperAuditQueryDTO query) {
        LambdaQueryWrapper<SysOperAudit> wrapper = buildOperWrapper(query);
        Page<SysOperAudit> page = operAuditMapper.selectPage(
                new Page<>(query.safePageNum(), query.safePageSize()), wrapper);
        return PageResult.of(page.getRecords(), page.getTotal(), page.getCurrent(), page.getSize());
    }

    /**
     * 预检当前筛选条件下的操作审计导出条数（硬上限 20,000 条）。
     */
    public Map<String, Object> checkOperExport(OperAuditQueryDTO query) {
        long count = countOperAudits(query);
        return Map.of(
                "totalCount", count,
                "maxExportRows", MAX_EXPORT_ROWS,
                "allowed", count <= MAX_EXPORT_ROWS
        );
    }

    /**
     * 按主键游标分批流式导出操作审计 Excel（上限 20,000 条，超限硬拦截）。
     */
    public void exportOperAudits(OperAuditQueryDTO query, HttpServletResponse response) {
        long total = countOperAudits(query);
        if (total > MAX_EXPORT_ROWS) {
            throw new BizException("当前筛选条件共命中 " + total + " 条记录，超出单次导出上限（" + MAX_EXPORT_ROWS + " 条），请缩小筛选范围后重试");
        }
        Map<String, String> actionLabels = dictService.mapAllItemLabels(DICT_AUDIT_ACTION);
        final Long[] cursorId = {null};
        final long[] exported = {0L};
        ExcelUtils.exportByBatch(response, "系统操作审计日志", "操作审计", OperAuditExportVO.class, () -> {
            if (exported[0] >= MAX_EXPORT_ROWS) {
                return List.of();
            }
            LambdaQueryWrapper<SysOperAudit> wrapper = buildOperFilterWrapper(query);
            if (cursorId[0] != null) {
                wrapper.lt(SysOperAudit::getId, cursorId[0]);
            }
            wrapper.orderByDesc(SysOperAudit::getId);
            int fetch = (int) Math.min(EXPORT_BATCH_SIZE, MAX_EXPORT_ROWS - exported[0]);
            Page<SysOperAudit> batchPage = new Page<>(1, fetch, false);
            batchPage.setMaxLimit((long) fetch);
            List<SysOperAudit> records = operAuditMapper.selectPage(batchPage, wrapper).getRecords();
            if (records == null || records.isEmpty()) {
                return List.of();
            }
            cursorId[0] = records.get(records.size() - 1).getId();
            exported[0] += records.size();
            return records.stream().map(item -> {
                OperAuditExportVO vo = new OperAuditExportVO();
                vo.setTraceId(item.getTraceId());
                vo.setModuleTitle(item.getModuleTitle());
                String rawAction = item.getActionType();
                vo.setActionType(rawAction == null ? "" : actionLabels.getOrDefault(rawAction, rawAction));
                vo.setHttpMethod(item.getHttpMethod());
                vo.setRequestUri(item.getRequestUri());
                vo.setOperUserName(item.getOperUserName());
                vo.setClientIp(item.getClientIp());
                vo.setResultLabel(item.getResultStatus() != null && item.getResultStatus() == 1 ? "成功" : "失败");
                vo.setCostMillis(item.getCostMillis());
                vo.setOperTimeStr(DateTimeUtils.format(item.getOperTime()));
                return vo;
            }).toList();
        });
    }

    /**
     * 兼容历史调用：返回待导出列表（单次上限 20,000 条）。
     */
    public List<OperAuditExportVO> listOperAuditsForExport(OperAuditQueryDTO query) {
        long total = countOperAudits(query);
        if (total > MAX_EXPORT_ROWS) {
            throw new BizException("当前筛选条件共命中 " + total + " 条记录，超出单次导出上限（" + MAX_EXPORT_ROWS + " 条）");
        }
        LambdaQueryWrapper<SysOperAudit> wrapper = buildOperWrapper(query);
        Page<SysOperAudit> exportPage = new Page<>(1, MAX_EXPORT_ROWS, false);
        exportPage.setMaxLimit((long) MAX_EXPORT_ROWS);
        Page<SysOperAudit> page = operAuditMapper.selectPage(exportPage, wrapper);
        Map<String, String> actionLabels = dictService.mapAllItemLabels(DICT_AUDIT_ACTION);

        return page.getRecords().stream().map(item -> {
            OperAuditExportVO vo = new OperAuditExportVO();
            vo.setTraceId(item.getTraceId());
            vo.setModuleTitle(item.getModuleTitle());
            String rawAction = item.getActionType();
            vo.setActionType(rawAction == null ? "" : actionLabels.getOrDefault(rawAction, rawAction));
            vo.setHttpMethod(item.getHttpMethod());
            vo.setRequestUri(item.getRequestUri());
            vo.setOperUserName(item.getOperUserName());
            vo.setClientIp(item.getClientIp());
            vo.setResultLabel(item.getResultStatus() != null && item.getResultStatus() == 1 ? "成功" : "失败");
            vo.setCostMillis(item.getCostMillis());
            vo.setOperTimeStr(DateTimeUtils.format(item.getOperTime()));
            return vo;
        }).toList();
    }

    private long countOperAudits(OperAuditQueryDTO query) {
        Long cnt = operAuditMapper.selectCount(buildOperFilterWrapper(query));
        return cnt == null ? 0L : cnt;
    }

    /**
     * 分页检索登录安全日志（按事件时间与 ID 倒序）。
     */
    public PageResult<SysLoginAudit> pageLoginAudits(LoginAuditQueryDTO query) {
        LambdaQueryWrapper<SysLoginAudit> wrapper = new LambdaQueryWrapper<>();
        if (query.getUserAccount() != null && !query.getUserAccount().isBlank()) {
            wrapper.like(SysLoginAudit::getUserAccount, query.getUserAccount().trim().toLowerCase(Locale.ROOT));
        }
        if (query.getEventType() != null && !query.getEventType().isBlank()) {
            wrapper.eq(SysLoginAudit::getEventType, query.getEventType().trim());
        }
        if (query.getResultStatus() != null) {
            wrapper.eq(SysLoginAudit::getResultStatus, query.getResultStatus());
        }
        wrapper.orderByDesc(SysLoginAudit::getEventTime).orderByDesc(SysLoginAudit::getId);

        Page<SysLoginAudit> page = loginAuditMapper.selectPage(
                new Page<>(query.safePageNum(), query.safePageSize()), wrapper);
        return PageResult.of(page.getRecords(), page.getTotal(), page.getCurrent(), page.getSize());
    }

    /**
     * 供定时清理任务调用：物理删除指定截止时间之前的历史操作审计与登录日志。
     */
    public int cleanExpiredLogsBefore(LocalDateTime cutoffTime) {
        int c1 = operAuditMapper.delete(new LambdaQueryWrapper<SysOperAudit>().lt(SysOperAudit::getOperTime, cutoffTime));
        int c2 = loginAuditMapper.delete(new LambdaQueryWrapper<SysLoginAudit>().lt(SysLoginAudit::getEventTime, cutoffTime));
        return c1 + c2;
    }

    /**
     * 供第三方增量游标同步调用：按时间与上次最大 ID 游标拉取操作审计记录。
     */
    public List<SysOperAudit> pullIncrementalAfterCursor(LocalDateTime afterTime, Long lastId, int limit) {
        int safeLimit = Math.max(1, Math.min(limit, 500));
        // 预留 2 秒安全落库水位，避免并发异步审计事务尚未提交导致游标跳过低 ID 记录
        LocalDateTime settledUpperBound = LocalDateTime.now().minusSeconds(2);
        Page<SysOperAudit> page = operAuditMapper.selectPage(new Page<>(1, safeLimit, false),
                new LambdaQueryWrapper<SysOperAudit>()
                        .ge(afterTime != null, SysOperAudit::getOperTime, afterTime)
                        .lt(SysOperAudit::getOperTime, settledUpperBound)
                        .gt(lastId != null && lastId > 0, SysOperAudit::getId, lastId)
                        .orderByAsc(SysOperAudit::getId));
        return page.getRecords();
    }

    private String truncate(String s, int maxLen) {
        return (s != null && s.length() > maxLen) ? s.substring(0, maxLen) : s;
    }

    private LambdaQueryWrapper<SysOperAudit> buildOperFilterWrapper(OperAuditQueryDTO query) {
        LambdaQueryWrapper<SysOperAudit> wrapper = new LambdaQueryWrapper<>();
        if (query == null) {
            return wrapper;
        }
        if (query.getModuleTitle() != null && !query.getModuleTitle().isBlank()) {
            wrapper.like(SysOperAudit::getModuleTitle, query.getModuleTitle().trim());
        }
        if (query.getOperUserName() != null && !query.getOperUserName().isBlank()) {
            wrapper.like(SysOperAudit::getOperUserName, query.getOperUserName().trim());
        }
        if (query.getResultStatus() != null) {
            wrapper.eq(SysOperAudit::getResultStatus, query.getResultStatus());
        }
        if (query.getStartTime() != null) {
            wrapper.ge(SysOperAudit::getOperTime, query.getStartTime());
        }
        if (query.getEndTime() != null) {
            wrapper.le(SysOperAudit::getOperTime, query.getEndTime());
        }
        return wrapper;
    }

    private LambdaQueryWrapper<SysOperAudit> buildOperWrapper(OperAuditQueryDTO query) {
        LambdaQueryWrapper<SysOperAudit> wrapper = buildOperFilterWrapper(query);
        wrapper.orderByDesc(SysOperAudit::getOperTime).orderByDesc(SysOperAudit::getId);
        return wrapper;
    }
}
