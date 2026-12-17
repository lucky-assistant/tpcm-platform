package com.acjs.tpcm.framework.orm;

import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 原生数据库连接池（HikariCP）与数据库健康度监控采集服务
 * <p>
 * 无需开启高危老旧的 Druid 内置 Web 页面，直接通过 {@link HikariPoolMXBean} 采集实时连接池指标，
 * 并结合 {@link SlowSqlMonitorInterceptor} 在本系统原生权限保护与统一主题界面下安全呈现。
 * </p>
 */
@Service
public class DbPoolMonitorService {

    private static final Logger log = LoggerFactory.getLogger(DbPoolMonitorService.class);

    private final DataSource dataSource;
    private final SlowSqlMonitorInterceptor slowSqlInterceptor;

    private record DbMetadata(String productName, String productVersion) {
    }

    private volatile DbMetadata cachedMetadata;

    public DbPoolMonitorService(DataSource dataSource, SlowSqlMonitorInterceptor slowSqlInterceptor) {
        this.dataSource = dataSource;
        this.slowSqlInterceptor = slowSqlInterceptor;
    }

    /**
     * 采集当前数据源、HikariCP 连接池实时状态与最近慢 SQL 统计快照
     */
    public Map<String, Object> collectMetrics() {
        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("poolType", dataSource.getClass().getSimpleName());

        if (dataSource instanceof HikariDataSource hikari) {
            metrics.put("poolName", hikari.getPoolName());
            metrics.put("maximumPoolSize", hikari.getMaximumPoolSize());
            metrics.put("minimumIdle", hikari.getMinimumIdle());
            HikariPoolMXBean mxBean = hikari.getHikariPoolMXBean();
            if (mxBean != null) {
                metrics.put("activeConnections", mxBean.getActiveConnections());
                metrics.put("idleConnections", mxBean.getIdleConnections());
                metrics.put("totalConnections", mxBean.getTotalConnections());
                metrics.put("threadsAwaitingConnection", mxBean.getThreadsAwaitingConnection());
            }
        }

        // 惰性缓存底层数据库厂商名称与版本，通过不可变快照单次 volatile 发布，避免并发首读出现名称与版本不一致
        DbMetadata dbMeta = this.cachedMetadata;
        if (dbMeta == null) {
            try (Connection conn = dataSource.getConnection()) {
                DatabaseMetaData meta = conn.getMetaData();
                dbMeta = new DbMetadata(meta.getDatabaseProductName(), meta.getDatabaseProductVersion());
                this.cachedMetadata = dbMeta;
            } catch (Exception e) {
                log.warn("读取数据库元数据失败: {}", e.getMessage());
            }
        }
        metrics.put("databaseProductName", (dbMeta != null && dbMeta.productName() != null) ? dbMeta.productName() : "Unknown");
        if (dbMeta != null && dbMeta.productVersion() != null) {
            metrics.put("databaseProductVersion", dbMeta.productVersion());
        }

        List<?> slowSqlList = slowSqlInterceptor.getRecentSlowSqlList();
        metrics.put("recentSlowSqlCount", slowSqlList.size());
        metrics.put("recentSlowSqlList", slowSqlList);
        return metrics;
    }
}
