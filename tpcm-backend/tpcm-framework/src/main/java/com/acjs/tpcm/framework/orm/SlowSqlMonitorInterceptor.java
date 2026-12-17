package com.acjs.tpcm.framework.orm;

import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.framework.config.TpcmProperties;
import org.apache.ibatis.executor.statement.StatementHandler;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.plugin.Interceptor;
import org.apache.ibatis.plugin.Intercepts;
import org.apache.ibatis.plugin.Invocation;
import org.apache.ibatis.plugin.Signature;
import org.apache.ibatis.session.ResultHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

import java.sql.Statement;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * 轻量级原生慢 SQL 监控拦截器（基于 {@link System#nanoTime()} 单调计时，替代臃肿的 Druid SQL 解析器）
 * <p>
 * 核心作用：
 * 1. 不解析或篡改原始 SQL 语法树，100% 兼容 PostgreSQL、MySQL、达梦、人大金仓、openGauss 全部方言语法；
 * 2. 当单条 SQL 执行耗时超过配置阈值（默认 500ms）时，自动经 {@code SQL_SLOW_LOGGER} 输出慢 SQL 告警日志；
 * 3. 在内存定长无锁双端队列中保留最近 N 条慢 SQL 快照（默认 100 条），供后台原生监控面板安全查阅。
 * </p>
 */
@Component
@Intercepts({
        @Signature(type = StatementHandler.class, method = "query", args = {Statement.class, ResultHandler.class}),
        @Signature(type = StatementHandler.class, method = "update", args = {Statement.class}),
        @Signature(type = StatementHandler.class, method = "batch", args = {Statement.class})
})
public class SlowSqlMonitorInterceptor implements Interceptor {

    private static final Logger slowSqlLog = LoggerFactory.getLogger("SQL_SLOW_LOGGER");

    private final TpcmProperties properties;
    private final ConcurrentLinkedDeque<SlowSqlRecord> recentSlowSqlDeque = new ConcurrentLinkedDeque<>();

    /**
     * 慢 SQL 内存快照记录模型
     */
    public record SlowSqlRecord(
            String sqlSummary,
            long costMillis,
            String traceId,
            LocalDateTime occurredTime
    ) {
    }

    public SlowSqlMonitorInterceptor(TpcmProperties properties) {
        this.properties = properties;
    }

    @Override
    public Object intercept(Invocation invocation) throws Throwable {
        long startNano = System.nanoTime();
        try {
            return invocation.proceed();
        } finally {
            long costMillis = (System.nanoTime() - startNano) / 1_000_000L;
            long threshold = properties.getSlowSql().getThresholdMs();
            if (costMillis >= threshold && invocation.getTarget() instanceof StatementHandler handler) {
                recordSlowSql(handler.getBoundSql(), costMillis);
            }
        }
    }

    private void recordSlowSql(BoundSql boundSql, long costMillis) {
        if (boundSql == null || boundSql.getSql() == null) {
            return;
        }
        // 压缩多余空白换行，截取前 500 字符防止大批量 INSERT 占用过多内存
        String normalizedSql = boundSql.getSql().replaceAll("\\s+", " ").trim();
        if (normalizedSql.length() > 500) {
            normalizedSql = normalizedSql.substring(0, 500) + "...";
        }
        String traceId = MDC.get(ApiResult.TRACE_ID_KEY);
        slowSqlLog.warn("[SLOW-SQL] 耗时={}ms | traceId={} | SQL={}", costMillis, traceId, normalizedSql);

        recentSlowSqlDeque.addFirst(new SlowSqlRecord(normalizedSql, costMillis, traceId, LocalDateTime.now()));
        int maxKeep = Math.max(10, properties.getSlowSql().getMaxRecentSize());
        while (recentSlowSqlDeque.size() > maxKeep) {
            recentSlowSqlDeque.pollLast();
        }
    }

    /**
     * 获取最近的慢 SQL 快照列表（按发生时间倒序）
     */
    public List<SlowSqlRecord> getRecentSlowSqlList() {
        return new ArrayList<>(recentSlowSqlDeque);
    }
}
