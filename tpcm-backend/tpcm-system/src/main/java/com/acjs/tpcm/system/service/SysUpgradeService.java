package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.framework.audit.AuditContext;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.orm.TransactionUtils;
import com.acjs.tpcm.system.domain.entity.SysUpgradeRecord;
import com.acjs.tpcm.system.domain.vo.UpgradeOverviewVO;
import com.acjs.tpcm.system.mapper.SysUpgradeRecordMapper;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 平台版本升级管理核心服务
 * <p>
 * 职责边界：
 * 1. Java 端负责升级包上传、基于 {@code manifest.json} 内嵌逐文件清单的 SHA-256 自动完整性校验、
 *    同版本防重校验、状态机管控（含物理删除边界与超时自愈）与结果同步；
 * 2. 实际停服、备份、SQL 增量执行、替换产物、重启、健康探活与异常自动回滚，交由独立于 JVM 进程组的固定白名单脚本完成。
 * </p>
 */
@Service
public class SysUpgradeService {

    private static final Logger log = LoggerFactory.getLogger(SysUpgradeService.class);

    public static final String STATUS_READY = "READY";
    public static final String STATUS_UPGRADING = "UPGRADING";
    public static final String STATUS_SUCCESS = "SUCCESS";
    public static final String STATUS_FAILED = "FAILED";
    public static final String STATUS_AUTO_ROLLED_BACK = "AUTO_ROLLED_BACK";
    public static final String STATUS_ROLLED_BACK = "ROLLED_BACK";
    public static final String STATUS_ROLLBACK_FAILED = "ROLLBACK_FAILED";

    private static final String UPGRADE_LOCK_KEY = "tpcm:upgrade:exec-lock";
    private static final long UPGRADING_STALE_MINUTES = 15L;
    private static final int MAX_MANIFEST_BYTES = 1024 * 1024;
    private static final int MAX_ARCHIVE_ENTRIES = 10_000;
    private static final long MAX_UNCOMPRESSED_BYTES = 1536L * 1024 * 1024;
    private static final int[] STARTUP_RESULT_DELAYS_SECONDS = {2, 5, 10, 20, 40};
    private static final Pattern SAFE_VERSION_PATTERN = Pattern.compile("^[0-9A-Za-z._-]{1,64}$");

    private final SysUpgradeRecordMapper upgradeMapper;
    private final SysConfigService configService;
    private final RedisUtils redisUtils;
    private final TransactionTemplate transactionTemplate;

    private volatile ScheduledExecutorService startupSyncExecutor;

    @Value("${tpcm.upgrade.current-version:1.0.0.0}")
    private String fallbackVersion;

    @Value("${tpcm.upgrade.storage-dir:/opt/trusttpcm/data/upgrades}")
    private String storageDir;

    @Value("${tpcm.upgrade.backup-dir:/opt/trusttpcm/data/backups}")
    private String backupDir;

    @Value("${tpcm.upgrade.script-path:/opt/trusttpcm/scripts/upgrade.sh}")
    private String scriptPath;

    @Value("${spring.datasource.url:}")
    private String datasourceUrl;

    @Value("${spring.datasource.username:actrust}")
    private String datasourceUsername;

    @Value("${spring.datasource.password:TrustDB@15793}")
    private String datasourcePassword;

    @Autowired
    public SysUpgradeService(
            SysUpgradeRecordMapper upgradeMapper,
            SysConfigService configService,
            RedisUtils redisUtils,
            ObjectProvider<TransactionTemplate> transactionTemplateProvider) {
        this(upgradeMapper, configService, redisUtils, transactionTemplateProvider.getIfAvailable());
    }

    /**
     * 便于单元测试直接装配的构造函数（可不传 TransactionTemplate）
     */
    public SysUpgradeService(
            SysUpgradeRecordMapper upgradeMapper,
            SysConfigService configService,
            RedisUtils redisUtils,
            TransactionTemplate transactionTemplate) {
        this.upgradeMapper = upgradeMapper;
        this.configService = configService;
        this.redisUtils = redisUtils;
        this.transactionTemplate = transactionTemplate;
    }

    @PostConstruct
    public void onStartupSyncResult() {
        try {
            // 启动时清理版本号缓存，确保 SSH 手动升级后直接读取数据库最新版本号（无需脚本操作 Redis）
            redisUtils.delete("tpcm:config:" + SysConfigService.KEY_APP_VERSION);
            syncLastScriptResultIfPresent();
        } catch (Exception e) {
            log.warn("启动同步升级脚本执行结果时出现非致命异常: {}", e.getMessage());
        }
    }

    /**
     * upgrade.sh 先拉起新进程再完成 wait_health 并写 .last_result，
     * 因此在应用完全就绪后做短窗口退避探测，确保无需人工打开升级页面也能自动同步新版本号与释放锁。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void onApplicationReady() {
        if (startupSyncExecutor != null) {
            return;
        }
        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "tpcm-upgrade-result-sync");
            t.setDaemon(true);
            return t;
        });
        this.startupSyncExecutor = executor;
        AtomicInteger attempt = new AtomicInteger(0);
        scheduleNextStartupSync(executor, attempt);
    }

    private void scheduleNextStartupSync(ScheduledExecutorService executor, AtomicInteger attempt) {
        int idx = attempt.getAndIncrement();
        if (idx >= STARTUP_RESULT_DELAYS_SECONDS.length || executor.isShutdown()) {
            executor.shutdown();
            return;
        }
        int delay = STARTUP_RESULT_DELAYS_SECONDS[idx];
        executor.schedule(() -> {
            try {
                boolean consumed = syncLastScriptResultIfPresent();
                if (consumed) {
                    executor.shutdown();
                    return;
                }
            } catch (Exception e) {
                log.debug("启动后补扫升级结果异常: {}", e.getMessage());
            }
            if (attempt.get() >= STARTUP_RESULT_DELAYS_SECONDS.length) {
                executor.shutdown();
            } else {
                scheduleNextStartupSync(executor, attempt);
            }
        }, delay, TimeUnit.SECONDS);
    }

    @PreDestroy
    public void shutdownSyncScheduler() {
        ScheduledExecutorService executor = this.startupSyncExecutor;
        if (executor != null && !executor.isShutdown()) {
            executor.shutdownNow();
        }
    }

    public String getCurrentVersion() {
        return configService.getValue(SysConfigService.KEY_APP_VERSION, fallbackVersion);
    }

    public UpgradeOverviewVO getOverview() {
        return getOverview(null, null);
    }

    public UpgradeOverviewVO getOverview(String versionNo, String upgradeStatus) {
        syncAndRecoverState();
        String currentVersion = getCurrentVersion();
        List<SysUpgradeRecord> allRecords = upgradeMapper.selectList(
                new LambdaQueryWrapper<SysUpgradeRecord>()
                        .orderByDesc(SysUpgradeRecord::getCreateTime)
                        .orderByDesc(SysUpgradeRecord::getId));

        SysUpgradeRecord rollbackCandidate = allRecords.stream()
                .filter(r -> isRollbackCandidate(r, currentVersion))
                .findFirst()
                .orElse(null);

        List<SysUpgradeRecord> filtered = allRecords.stream()
                .filter(r -> versionNo == null || versionNo.isBlank()
                        || (r.getVersionNo() != null && r.getVersionNo().toLowerCase(Locale.ROOT)
                        .contains(versionNo.trim().toLowerCase(Locale.ROOT))))
                .filter(r -> upgradeStatus == null || upgradeStatus.isBlank()
                        || upgradeStatus.trim().equalsIgnoreCase(r.getUpgradeStatus()))
                .toList();

        return new UpgradeOverviewVO(currentVersion, rollbackCandidate, filtered);
    }

    /**
     * 上传标准升级包，自动解析 manifest.json 并逐文件强校验内嵌 SHA-256 清单。
     */
    @Transactional(rollbackFor = Exception.class)
    public SysUpgradeRecord uploadPackage(MultipartFile file) {
        // 一、输入校验
        if (file == null || file.isEmpty()) {
            throw new BizException("请先选择要上传的升级包文件（.tar.gz 或 .zip）");
        }
        String originalName = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().trim();
        String lowerName = originalName.toLowerCase(Locale.ROOT);
        boolean isTarGz = lowerName.endsWith(".tar.gz") || lowerName.endsWith(".tgz");
        boolean isZip = lowerName.endsWith(".zip");
        if (!isTarGz && !isZip) {
            throw new BizException("仅支持标准升级包格式：.tar.gz、.tgz 或 .zip");
        }

        Path storageRoot = Paths.get(storageDir).toAbsolutePath().normalize();
        try {
            Files.createDirectories(storageRoot);
        } catch (IOException e) {
            throw new BizException("无法创建升级包存储目录: " + storageRoot);
        }

        String safeFileName = System.currentTimeMillis() + "_" + originalName.replaceAll("[^0-9A-Za-z._-]", "_");
        Path savedPath = storageRoot.resolve(safeFileName).normalize();
        if (!savedPath.startsWith(storageRoot)) {
            throw new BizException("非法的升级包文件名");
        }

        try {
            // 二、落盘并解析校验包内 manifest.json 与逐文件 SHA-256 清单
            file.transferTo(savedPath);
            String packageSha256 = computeSha256Hex(savedPath);

            ParsedPackageMeta meta = inspectAndVerifyArchive(savedPath, isTarGz);
            if (!meta.manifestFound) {
                throw new BizException("升级包内缺少 manifest.json 描述文件，请使用标准打包脚本生成升级包");
            }
            if (meta.version == null || !SAFE_VERSION_PATTERN.matcher(meta.version).matches()) {
                throw new BizException("升级包 manifest.json 缺少合法版本号 (version)");
            }
            if (!meta.includesBackend && !meta.includesFrontend && !meta.includesSql) {
                throw new BizException("升级包内未检测到任何可升级产物（backend/tpcm-admin.jar、frontend/dist 或 sql/upgrade.sql）");
            }

            // 三、业务前置条件：与当前运行版本防重 + 与待升级/执行中记录防重
            String currentVersion = getCurrentVersion();
            if (meta.version.equalsIgnoreCase(currentVersion)) {
                throw new BizException("升级包版本 [" + meta.version + "] 与当前运行版本相同，无需重复升级");
            }
            long activeSameVerCount = upgradeMapper.selectCount(new LambdaQueryWrapper<SysUpgradeRecord>()
                    .eq(SysUpgradeRecord::getVersionNo, meta.version)
                    .in(SysUpgradeRecord::getUpgradeStatus, STATUS_READY, STATUS_UPGRADING));
            if (activeSameVerCount > 0) {
                throw new BizException("已存在相同版本 [" + meta.version + "] 的待升级或执行中记录，请勿重复上传");
            }

            // 四、核心写入
            SysUpgradeRecord record = new SysUpgradeRecord();
            record.setVersionNo(meta.version);
            record.setPreviousVersion(currentVersion);
            record.setPackageName(originalName);
            record.setPackagePath(savedPath.toString());
            record.setPackageSize(Files.size(savedPath));
            record.setChecksumAlg("SHA-256");
            record.setChecksumValue(packageSha256);
            record.setIncludesBackend(meta.includesBackend ? 1 : 0);
            record.setIncludesFrontend(meta.includesFrontend ? 1 : 0);
            record.setIncludesSql(meta.includesSql ? 1 : 0);
            record.setReleaseNotes(meta.releaseNotes);
            record.setUpgradeStatus(STATUS_READY);
            record.setRollbackAvailable(0);
            upgradeMapper.insert(record);
            return record;
        } catch (BizException e) {
            deleteQuietly(savedPath);
            throw e;
        } catch (Exception e) {
            deleteQuietly(savedPath);
            throw new BizException("解析升级包失败: " + e.getMessage());
        }
    }

    public void executeUpgrade(Long recordId) {
        syncAndRecoverState();
        SysUpgradeRecord record = upgradeMapper.selectById(recordId);
        if (record == null) {
            throw new BizException("升级记录不存在");
        }
        if (!STATUS_READY.equals(record.getUpgradeStatus()) && !STATUS_FAILED.equals(record.getUpgradeStatus())) {
            throw new BizException("当前升级包状态为 [" + record.getUpgradeStatus() + "]，不允许重复执行");
        }
        String currentVer = getCurrentVersion();
        if (record.getVersionNo() != null && record.getVersionNo().equalsIgnoreCase(currentVer)) {
            throw new BizException("目标版本 [" + record.getVersionNo() + "] 已是当前运行版本，无需重复升级");
        }
        if (record.getPackagePath() == null || record.getPackagePath().isBlank()) {
            throw new BizException("升级包文件路径缺失，无法执行升级");
        }
        Path pkgPath = Paths.get(record.getPackagePath());
        if (!Files.exists(pkgPath)) {
            throw new BizException("升级包文件不存在: " + pkgPath);
        }
        Path script = Paths.get(scriptPath);
        if (!Files.isExecutable(script)) {
            throw new BizException("服务端升级脚本不存在或不可执行: " + scriptPath);
        }
        if (!redisUtils.setIfAbsent(UPGRADE_LOCK_KEY, String.valueOf(recordId), Duration.ofMinutes(10))) {
            throw new BizException("当前已有升级或回退任务正在执行，请稍候");
        }

        String originalStatus = record.getUpgradeStatus();
        String originalPrevVersion = record.getPreviousVersion();
        String originalBackupDir = record.getBackupDir();
        boolean markedUpgrading = false;
        try {
            // 执行前再次校验整包 SHA-256，防止文件落盘后损坏或被篡改
            String actualSha256 = computeSha256Hex(pkgPath);
            if (!actualSha256.equalsIgnoreCase(record.getChecksumValue())) {
                throw new BizException("升级包落盘校验失败（SHA-256 不匹配），已拒绝执行");
            }

            String targetBackupDir = Paths.get(backupDir, "upg_" + record.getId()).toAbsolutePath().normalize().toString();
            upgradeMapper.update(null, new LambdaUpdateWrapper<SysUpgradeRecord>()
                    .eq(SysUpgradeRecord::getId, record.getId())
                    .set(SysUpgradeRecord::getPreviousVersion, currentVer)
                    .set(SysUpgradeRecord::getBackupDir, targetBackupDir)
                    .set(SysUpgradeRecord::getUpgradeStatus, STATUS_UPGRADING)
                    .set(SysUpgradeRecord::getExecTime, LocalDateTime.now())
                    .set(SysUpgradeRecord::getFinishTime, null)
                    .set(SysUpgradeRecord::getExecLog, "已提交升级指令，正在由独立运维脚本执行备份与替换..."));
            markedUpgrading = true;

            launchDetachedScript("apply",
                    String.valueOf(record.getId()),
                    pkgPath.toAbsolutePath().normalize().toString(),
                    targetBackupDir,
                    record.getVersionNo());
        } catch (Exception e) {
            if (markedUpgrading) {
                // 脚本拉起失败时立即回滚 UPGRADING 状态，避免记录永久卡死无法重试或删除
                revertUpgradingStatus(record.getId(), originalStatus, originalPrevVersion, originalBackupDir,
                        record.getRollbackAvailable(), "触发升级脚本失败: " + e.getMessage());
            }
            redisUtils.delete(UPGRADE_LOCK_KEY);
            throw (e instanceof BizException be) ? be : new BizException("触发升级脚本失败: " + e.getMessage());
        }
    }

    public void rollbackUpgrade(Long recordId) {
        syncAndRecoverState();
        SysUpgradeRecord record = upgradeMapper.selectById(recordId);
        if (record == null) {
            throw new BizException("升级记录不存在");
        }
        String currentVersion = getCurrentVersion();
        boolean statusAllowed = STATUS_ROLLBACK_FAILED.equals(record.getUpgradeStatus())
                || (STATUS_SUCCESS.equals(record.getUpgradeStatus())
                && record.getVersionNo() != null
                && record.getVersionNo().equalsIgnoreCase(currentVersion));
        if (!statusAllowed || !Integer.valueOf(1).equals(record.getRollbackAvailable())) {
            throw new BizException("仅允许对最近一次与当前运行版本一致的成功升级（或回退失败的同版本记录）执行回退");
        }
        if (record.getBackupDir() == null || !Files.isDirectory(Paths.get(record.getBackupDir()))) {
            throw new BizException("对应的备份快照目录不存在，无法执行回退: " + record.getBackupDir());
        }
        Path script = Paths.get(scriptPath);
        if (!Files.isExecutable(script)) {
            throw new BizException("服务端升级脚本不存在或不可执行: " + scriptPath);
        }
        if (!redisUtils.setIfAbsent(UPGRADE_LOCK_KEY, "rollback_" + recordId, Duration.ofMinutes(10))) {
            throw new BizException("当前已有升级或回退任务正在执行，请稍候");
        }

        String originalStatus = record.getUpgradeStatus();
        String originalPrevVersion = record.getPreviousVersion();
        String originalBackupDir = record.getBackupDir();
        boolean markedUpgrading = false;
        try {
            upgradeMapper.update(null, new LambdaUpdateWrapper<SysUpgradeRecord>()
                    .eq(SysUpgradeRecord::getId, record.getId())
                    .set(SysUpgradeRecord::getUpgradeStatus, STATUS_UPGRADING)
                    .set(SysUpgradeRecord::getExecTime, LocalDateTime.now())
                    .set(SysUpgradeRecord::getFinishTime, null)
                    .set(SysUpgradeRecord::getExecLog, "已提交回退指令，正在恢复上一版本备份并重启服务..."));
            markedUpgrading = true;

            launchDetachedScript("rollback",
                    String.valueOf(record.getId()),
                    record.getBackupDir(),
                    record.getPreviousVersion() == null ? fallbackVersion : record.getPreviousVersion());
        } catch (Exception e) {
            if (markedUpgrading) {
                revertUpgradingStatus(record.getId(), originalStatus, originalPrevVersion, originalBackupDir,
                        record.getRollbackAvailable(), "触发回退脚本失败: " + e.getMessage());
            }
            redisUtils.delete(UPGRADE_LOCK_KEY);
            throw (e instanceof BizException be) ? be : new BizException("触发回退脚本失败: " + e.getMessage());
        }
    }

    public String getUpgradeLog(Long recordId) {
        syncAndRecoverState();
        SysUpgradeRecord record = upgradeMapper.selectById(recordId);
        if (record == null) {
            throw new BizException("升级记录不存在");
        }
        Path liveLog = Paths.get(storageDir, "upgrade_" + recordId + ".log");
        if (Files.exists(liveLog)) {
            try {
                String content = Files.readString(liveLog, StandardCharsets.UTF_8);
                if (!content.isBlank()) {
                    return content;
                }
            } catch (IOException ignored) {
            }
        }
        return record.getExecLog() == null ? "暂无执行日志" : record.getExecLog();
    }

    /**
     * 物理删除升级记录（白名单：仅允许删除 READY 与 FAILED）。
     * 事务提交后同步清理服务端落盘升级包文件与对应执行日志文件。
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteRecord(Long recordId) {
        syncAndRecoverState();
        SysUpgradeRecord record = upgradeMapper.selectById(recordId);
        if (record == null) {
            return;
        }
        String status = record.getUpgradeStatus();
        if (!STATUS_READY.equals(status) && !STATUS_FAILED.equals(status)) {
            throw new BizException("仅允许删除待升级或升级失败的记录，历史升级与回退履历受审计保护不可删除");
        }
        AuditContext.setSummary("删除升级包记录 V" + record.getVersionNo() + "（ID=" + recordId + ", 状态=" + status + "）");
        upgradeMapper.deleteById(recordId);
        String packagePath = record.getPackagePath();
        Path logPath = Paths.get(storageDir, "upgrade_" + recordId + ".log");
        // 物理文件清理延后至数据库事务提交后执行，避免事务回滚时丢失升级包文件
        TransactionUtils.afterCommit(() -> {
            if (packagePath != null && !packagePath.isBlank()) {
                deleteQuietly(Paths.get(packagePath));
            }
            deleteQuietly(logPath);
        });
    }

    private void syncAndRecoverState() {
        syncLastScriptResultIfPresent();
        recoverStaleUpgradingRecords();
    }

    /**
     * 同步独立运维脚本写回的执行结果文件，更新数据库记录状态与当前系统版本号。
     *
     * @return 是否成功消费并删除了 .last_result 文件
     */
    public synchronized boolean syncLastScriptResultIfPresent() {
        Path resultFile = Paths.get(storageDir, ".last_result");
        if (!Files.exists(resultFile)) {
            return false;
        }
        try {
            String raw = Files.readString(resultFile, StandardCharsets.UTF_8).trim();
            if (raw.isEmpty()) {
                return false;
            }
            Map<String, Object> data = JsonUtils.parseMap(raw);
            if (data == null || data.get("recordId") == null || data.get("status") == null) {
                return false;
            }
            Long recordId = Long.parseLong(String.valueOf(data.get("recordId")));
            String status = String.valueOf(data.get("status"));
            String targetVersion = data.get("version") == null ? null : String.valueOf(data.get("version"));
            String message = data.get("message") == null ? "" : String.valueOf(data.get("message"));

            Path logFile = Paths.get(storageDir, "upgrade_" + recordId + ".log");
            String fullLog = Files.exists(logFile) ? Files.readString(logFile, StandardCharsets.UTF_8) : message;
            if (fullLog.length() > 8000) {
                fullLog = fullLog.substring(fullLog.length() - 8000);
            }

            final String finalLog = fullLog;
            Runnable applyDbUpdates = () -> {
                if (STATUS_SUCCESS.equals(status)) {
                    // 仅允许回退最近一次成功升级：先清零其余记录的 rollback_available
                    upgradeMapper.update(null, new LambdaUpdateWrapper<SysUpgradeRecord>()
                            .set(SysUpgradeRecord::getRollbackAvailable, 0));
                    upgradeMapper.update(null, new LambdaUpdateWrapper<SysUpgradeRecord>()
                            .eq(SysUpgradeRecord::getId, recordId)
                            .set(SysUpgradeRecord::getUpgradeStatus, STATUS_SUCCESS)
                            .set(SysUpgradeRecord::getRollbackAvailable, 1)
                            .set(SysUpgradeRecord::getExecLog, finalLog)
                            .set(SysUpgradeRecord::getFinishTime, LocalDateTime.now()));
                    if (targetVersion != null && !targetVersion.isBlank()) {
                        configService.updateAppVersion(targetVersion);
                    }
                } else if (STATUS_ROLLED_BACK.equals(status)) {
                    upgradeMapper.update(null, new LambdaUpdateWrapper<SysUpgradeRecord>()
                            .eq(SysUpgradeRecord::getId, recordId)
                            .set(SysUpgradeRecord::getUpgradeStatus, STATUS_ROLLED_BACK)
                            .set(SysUpgradeRecord::getRollbackAvailable, 0)
                            .set(SysUpgradeRecord::getExecLog, finalLog)
                            .set(SysUpgradeRecord::getFinishTime, LocalDateTime.now()));
                    if (targetVersion != null && !targetVersion.isBlank()) {
                        configService.updateAppVersion(targetVersion);
                    }
                } else if (STATUS_ROLLBACK_FAILED.equals(status)) {
                    SysUpgradeRecord existing = upgradeMapper.selectById(recordId);
                    int keepRollback = (existing != null && existing.getBackupDir() != null
                            && Files.isDirectory(Paths.get(existing.getBackupDir()))) ? 1 : 0;
                    upgradeMapper.update(null, new LambdaUpdateWrapper<SysUpgradeRecord>()
                            .eq(SysUpgradeRecord::getId, recordId)
                            .set(SysUpgradeRecord::getUpgradeStatus, STATUS_ROLLBACK_FAILED)
                            .set(SysUpgradeRecord::getRollbackAvailable, keepRollback)
                            .set(SysUpgradeRecord::getExecLog, finalLog)
                            .set(SysUpgradeRecord::getFinishTime, LocalDateTime.now()));
                } else {
                    upgradeMapper.update(null, new LambdaUpdateWrapper<SysUpgradeRecord>()
                            .eq(SysUpgradeRecord::getId, recordId)
                            .set(SysUpgradeRecord::getUpgradeStatus, status)
                            .set(SysUpgradeRecord::getRollbackAvailable, 0)
                            .set(SysUpgradeRecord::getExecLog, finalLog)
                            .set(SysUpgradeRecord::getFinishTime, LocalDateTime.now()));
                }
            };
            if (transactionTemplate != null) {
                transactionTemplate.executeWithoutResult(txStatus -> applyDbUpdates.run());
            } else {
                applyDbUpdates.run();
            }
            Files.deleteIfExists(resultFile);
            redisUtils.delete(UPGRADE_LOCK_KEY);
            return true;
        } catch (Exception e) {
            log.warn("解析升级结果文件失败: {}", e.getMessage());
            return false;
        }
    }

    /**
     * 超时自愈：仅当 .last_result 不存在且 Redis 执行锁已失效时，将长期卡死在 UPGRADING 的记录收敛为失败态，
     * 防止因脚本被 kill -9 或宿主机断电导致升级页面永久锁定。
     */
    void recoverStaleUpgradingRecords() {
        Path resultFile = Paths.get(storageDir, ".last_result");
        if (Files.exists(resultFile)) {
            return;
        }
        if (redisUtils.getString(UPGRADE_LOCK_KEY) != null) {
            return;
        }
        LocalDateTime threshold = LocalDateTime.now().minusMinutes(UPGRADING_STALE_MINUTES);
        List<SysUpgradeRecord> staleList = upgradeMapper.selectList(new LambdaQueryWrapper<SysUpgradeRecord>()
                .eq(SysUpgradeRecord::getUpgradeStatus, STATUS_UPGRADING)
                .lt(SysUpgradeRecord::getExecTime, threshold));
        if (staleList == null || staleList.isEmpty()) {
            return;
        }
        LocalDateTime now = LocalDateTime.now();
        for (SysUpgradeRecord record : staleList) {
            boolean wasRollback = Integer.valueOf(1).equals(record.getRollbackAvailable());
            String recoveredStatus = wasRollback ? STATUS_ROLLBACK_FAILED : STATUS_FAILED;
            String oldLog = record.getExecLog() == null ? "" : record.getExecLog();
            String notice = (oldLog.isEmpty() ? "" : oldLog + "\n")
                    + "[系统自愈] 任务执行超过 " + UPGRADING_STALE_MINUTES
                    + " 分钟且执行锁已失效、未收到脚本结果，已自动收敛为 " + recoveredStatus + "，请检查升级日志与服务状态。";
            if (notice.length() > 8000) {
                notice = notice.substring(notice.length() - 8000);
            }
            upgradeMapper.update(null, new LambdaUpdateWrapper<SysUpgradeRecord>()
                    .eq(SysUpgradeRecord::getId, record.getId())
                    .eq(SysUpgradeRecord::getUpgradeStatus, STATUS_UPGRADING)
                    .set(SysUpgradeRecord::getUpgradeStatus, recoveredStatus)
                    .set(SysUpgradeRecord::getExecLog, notice)
                    .set(SysUpgradeRecord::getFinishTime, now));
            log.warn("检测到卡死的 UPGRADING 升级记录 [id={}, version={}]，已自动收敛为 {}",
                    record.getId(), record.getVersionNo(), recoveredStatus);
        }
    }

    private boolean isRollbackCandidate(SysUpgradeRecord record, String currentVersion) {
        if (record == null || !Integer.valueOf(1).equals(record.getRollbackAvailable())) {
            return false;
        }
        if (record.getBackupDir() == null || record.getBackupDir().isBlank()
                || !Files.isDirectory(Paths.get(record.getBackupDir()))) {
            return false;
        }
        if (STATUS_ROLLBACK_FAILED.equals(record.getUpgradeStatus())) {
            return true;
        }
        return STATUS_SUCCESS.equals(record.getUpgradeStatus())
                && record.getVersionNo() != null
                && record.getVersionNo().equalsIgnoreCase(currentVersion);
    }

    /**
     * 独立封装升级包摘要计算方法（当前固定 SHA-256；未来若遇等保要求切换国密 SM3，仅需替换此方法内部实现）
     */
    public String computeSha256Hex(Path file) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        try (InputStream in = new BufferedInputStream(Files.newInputStream(file))) {
            byte[] buf = new byte[8192];
            int len;
            while ((len = in.read(buf)) != -1) {
                digest.update(buf, 0, len);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    void launchDetachedScript(String... args) throws IOException {
        List<String> cmd = new ArrayList<>();
        cmd.add("setsid");
        cmd.add(scriptPath);
        for (String arg : args) {
            cmd.add(arg);
        }
        ProcessBuilder pb = new ProcessBuilder(cmd);
        injectDatasourceEnv(pb.environment());
        pb.redirectErrorStream(true);
        pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
        pb.start();
    }

    /**
     * 将 Spring 已解析的数据源连接信息通过环境变量注入升级脚本，避免脚本硬编码或脆弱解析 YAML
     */
    private void injectDatasourceEnv(Map<String, String> env) {
        if (datasourceUsername != null && !datasourceUsername.isBlank()) {
            env.put("PG_USER", datasourceUsername.trim());
        }
        if (datasourcePassword != null && !datasourcePassword.isBlank()) {
            env.put("PG_PASS", datasourcePassword);
        }
        if (datasourceUrl != null && datasourceUrl.startsWith("jdbc:postgresql://")) {
            String rest = datasourceUrl.substring("jdbc:postgresql://".length());
            int qIdx = rest.indexOf('?');
            if (qIdx >= 0) {
                rest = rest.substring(0, qIdx);
            }
            int slashIdx = rest.indexOf('/');
            if (slashIdx > 0) {
                String hostPort = rest.substring(0, slashIdx);
                String dbName = rest.substring(slashIdx + 1);
                if (!dbName.isBlank()) {
                    env.put("PG_DB", dbName.trim());
                }
                int colonIdx = hostPort.lastIndexOf(':');
                if (colonIdx > 0) {
                    env.put("PG_HOST", hostPort.substring(0, colonIdx).trim());
                    env.put("PG_PORT", hostPort.substring(colonIdx + 1).trim());
                } else if (!hostPort.isBlank()) {
                    env.put("PG_HOST", hostPort.trim());
                }
            }
        }
    }

    private ParsedPackageMeta inspectAndVerifyArchive(Path archivePath, boolean isTarGz) throws Exception {
        ArchiveScanResult scan = isTarGz ? scanTarGz(archivePath) : scanZip(archivePath);
        if (scan.manifestJson == null) {
            return new ParsedPackageMeta();
        }
        ParsedPackageMeta meta = parseManifest(scan.manifestJson);
        meta.manifestFound = true;

        // 归一化相对路径：兼容根级 manifest.json 与单层顶层目录 <top>/manifest.json 两种打包结构
        String rootPrefix = scan.manifestPrefix;
        Map<String, String> actualFiles = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : scan.rawFileHashes.entrySet()) {
            String normalizedPath = stripRootPrefix(entry.getKey(), rootPrefix);
            actualFiles.put(normalizedPath, entry.getValue());
            detectArtifactEntry(normalizedPath, meta);
        }

        verifyManifestChecksums(meta, actualFiles);
        return meta;
    }

    /**
     * 使用 Apache Commons Compress 解析 tar.gz（原生兼容 POSIX / GNU LongLink / PAX 扩展头）。
     */
    private ArchiveScanResult scanTarGz(Path tarGzPath) throws Exception {
        ArchiveScanResult scan = new ArchiveScanResult();
        int entryCount = 0;
        long totalBytes = 0L;
        try (InputStream fis = new BufferedInputStream(Files.newInputStream(tarGzPath));
             GZIPInputStream gis = new GZIPInputStream(fis);
             TarArchiveInputStream tis = new TarArchiveInputStream(gis)) {
            TarArchiveEntry entry;
            while ((entry = tis.getNextEntry()) != null) {
                if (++entryCount > MAX_ARCHIVE_ENTRIES) {
                    throw new BizException("升级包条目数量超过安全上限 (" + MAX_ARCHIVE_ENTRIES + ")");
                }
                if (entry.isSymbolicLink() || entry.isLink()) {
                    throw new BizException("升级包内禁止包含软链接或硬链接条目: " + entry.getName());
                }
                String name = normalizeAndValidateEntryName(entry.getName());
                if (entry.isDirectory() || name.isEmpty()) {
                    continue;
                }
                if (isManifestEntry(name)) {
                    String json = readBoundedUtf8(tis, MAX_MANIFEST_BYTES);
                    totalBytes += json.getBytes(StandardCharsets.UTF_8).length;
                    ensureWithinSizeLimit(totalBytes);
                    setManifest(scan, name, json);
                } else if (entry.isFile()) {
                    HashAndSize hs = digestStream(tis, totalBytes);
                    totalBytes = hs.totalBytesAfter;
                    scan.rawFileHashes.put(name, hs.sha256Hex);
                }
            }
        }
        return scan;
    }

    private ArchiveScanResult scanZip(Path zipPath) throws Exception {
        ArchiveScanResult scan = new ArchiveScanResult();
        int entryCount = 0;
        long totalBytes = 0L;
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(Files.newInputStream(zipPath)))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (++entryCount > MAX_ARCHIVE_ENTRIES) {
                    throw new BizException("升级包条目数量超过安全上限 (" + MAX_ARCHIVE_ENTRIES + ")");
                }
                String name = normalizeAndValidateEntryName(entry.getName());
                if (entry.isDirectory() || name.isEmpty()) {
                    continue;
                }
                if (isManifestEntry(name)) {
                    String json = readBoundedUtf8(zis, MAX_MANIFEST_BYTES);
                    totalBytes += json.getBytes(StandardCharsets.UTF_8).length;
                    ensureWithinSizeLimit(totalBytes);
                    setManifest(scan, name, json);
                } else {
                    HashAndSize hs = digestStream(zis, totalBytes);
                    totalBytes = hs.totalBytesAfter;
                    scan.rawFileHashes.put(name, hs.sha256Hex);
                }
            }
        }
        return scan;
    }

    private void verifyManifestChecksums(ParsedPackageMeta meta, Map<String, String> actualFiles) {
        if (meta.checksumAlg != null && !meta.checksumAlg.isBlank()
                && !"SHA-256".equalsIgnoreCase(meta.checksumAlg.trim())) {
            throw new BizException("不支持的清单校验算法 [" + meta.checksumAlg + "]，当前仅支持 SHA-256");
        }
        if (meta.manifestFiles.isEmpty()) {
            throw new BizException("升级包 manifest.json 缺少 files 文件校验清单，请使用标准打包脚本重新打包");
        }

        Set<String> declaredPaths = new LinkedHashSet<>();
        for (Map.Entry<String, String> entry : meta.manifestFiles.entrySet()) {
            String relPath = normalizeAndValidateEntryName(entry.getKey());
            String expectedHash = entry.getValue() == null ? "" : entry.getValue().trim();
            if (relPath.isEmpty() || expectedHash.isEmpty()) {
                throw new BizException("升级包 manifest.json 中 files 清单存在空路径或空摘要值");
            }
            declaredPaths.add(relPath);
            String actualHash = actualFiles.get(relPath);
            if (actualHash == null) {
                throw new BizException("升级包校验失败：清单声明的文件缺失 [" + relPath + "]");
            }
            if (!actualHash.equalsIgnoreCase(expectedHash)) {
                throw new BizException("升级包校验失败：文件摘要不匹配 [" + relPath + "]，文件可能已损坏或被篡改");
            }
        }

        // 反向检查关键升级产物，防止夹带未在清单中登记的 JAR / 前端产物 / SQL 脚本
        for (String actualPath : actualFiles.keySet()) {
            if (isCriticalArtifactFile(actualPath) && !declaredPaths.contains(actualPath)) {
                throw new BizException("升级包校验失败：检测到未在 manifest.json 登记的产物文件 [" + actualPath + "]");
            }
        }
    }

    private boolean isCriticalArtifactFile(String path) {
        return path.equals("backend/tpcm-admin.jar")
                || path.startsWith("frontend/dist/")
                || path.equals("sql/upgrade.sql");
    }

    private void detectArtifactEntry(String name, ParsedPackageMeta meta) {
        if (name.equals("backend/tpcm-admin.jar")) {
            meta.includesBackend = true;
        } else if (name.startsWith("frontend/dist/")) {
            meta.includesFrontend = true;
        } else if (name.equals("sql/upgrade.sql")) {
            meta.includesSql = true;
        }
    }

    private ParsedPackageMeta parseManifest(String json) {
        ParsedPackageMeta meta = new ParsedPackageMeta();
        Map<String, Object> map = JsonUtils.parseMap(json);
        if (map == null) {
            throw new BizException("升级包 manifest.json 格式非法");
        }
        if (map.get("version") != null) {
            meta.version = String.valueOf(map.get("version")).trim();
        }
        if (map.get("releaseNotes") != null) {
            meta.releaseNotes = String.valueOf(map.get("releaseNotes")).trim();
        }
        if (map.get("checksumAlg") != null) {
            meta.checksumAlg = String.valueOf(map.get("checksumAlg")).trim();
        }
        Object filesObj = map.get("files");
        if (filesObj instanceof Map<?, ?> rawMap) {
            for (Map.Entry<?, ?> entry : rawMap.entrySet()) {
                if (entry.getKey() != null && entry.getValue() != null) {
                    meta.manifestFiles.put(String.valueOf(entry.getKey()), String.valueOf(entry.getValue()));
                }
            }
        }
        return meta;
    }

    private boolean isManifestEntry(String normalizedName) {
        return "manifest.json".equals(normalizedName)
                || (normalizedName.endsWith("/manifest.json") && normalizedName.indexOf('/') == normalizedName.lastIndexOf('/'));
    }

    private void setManifest(ArchiveScanResult scan, String normalizedName, String json) {
        if (scan.manifestJson != null) {
            throw new BizException("升级包内存在多个 manifest.json 文件，结构非法");
        }
        scan.manifestJson = json;
        int slash = normalizedName.lastIndexOf('/');
        scan.manifestPrefix = slash >= 0 ? normalizedName.substring(0, slash + 1) : "";
    }

    private String stripRootPrefix(String path, String rootPrefix) {
        if (rootPrefix != null && !rootPrefix.isEmpty() && path.startsWith(rootPrefix)) {
            return path.substring(rootPrefix.length());
        }
        return path;
    }

    private String normalizeAndValidateEntryName(String raw) {
        String s = raw == null ? "" : raw.replace('\\', '/').trim();
        while (s.startsWith("./")) {
            s = s.substring(2);
        }
        while (s.startsWith("/")) {
            s = s.substring(1);
        }
        while (s.endsWith("/")) {
            s = s.substring(0, s.length() - 1);
        }
        for (String segment : s.split("/")) {
            if ("..".equals(segment)) {
                throw new BizException("检测到非法路径穿越条目: " + raw);
            }
        }
        return s;
    }

    private HashAndSize digestStream(InputStream in, long currentTotalBytes) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[8192];
        long total = currentTotalBytes;
        int n;
        while ((n = in.read(buf)) != -1) {
            total += n;
            ensureWithinSizeLimit(total);
            digest.update(buf, 0, n);
        }
        return new HashAndSize(HexFormat.of().formatHex(digest.digest()), total);
    }

    private void ensureWithinSizeLimit(long totalBytes) {
        if (totalBytes > MAX_UNCOMPRESSED_BYTES) {
            throw new BizException("升级包解压后体积超过安全上限 (1.5GB)");
        }
    }

    private String readBoundedUtf8(InputStream in, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int total = 0;
        int n;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) {
                throw new BizException("升级包内 manifest.json 体积超过 1MB 上限");
            }
            out.write(buf, 0, n);
        }
        return out.toString(StandardCharsets.UTF_8);
    }

    private void revertUpgradingStatus(
            Long recordId,
            String originalStatus,
            String originalPrevVersion,
            String originalBackupDir,
            Integer originalRollbackAvailable,
            String reason) {
        try {
            upgradeMapper.update(null, new LambdaUpdateWrapper<SysUpgradeRecord>()
                    .eq(SysUpgradeRecord::getId, recordId)
                    .set(SysUpgradeRecord::getUpgradeStatus, originalStatus)
                    .set(SysUpgradeRecord::getPreviousVersion, originalPrevVersion)
                    .set(SysUpgradeRecord::getBackupDir, originalBackupDir)
                    .set(SysUpgradeRecord::getRollbackAvailable, originalRollbackAvailable)
                    .set(SysUpgradeRecord::getExecLog, reason));
        } catch (Exception revertEx) {
            log.error("回滚升级记录状态失败 [recordId={}]: {}", recordId, revertEx.getMessage());
        }
    }

    private void deleteQuietly(Path path) {
        if (path == null) {
            return;
        }
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
        }
    }

    private static class ArchiveScanResult {
        String manifestJson;
        String manifestPrefix = "";
        final Map<String, String> rawFileHashes = new LinkedHashMap<>();
    }

    private record HashAndSize(String sha256Hex, long totalBytesAfter) {
    }

    private static class ParsedPackageMeta {
        boolean manifestFound;
        String version;
        String releaseNotes = "";
        String checksumAlg = "SHA-256";
        final Map<String, String> manifestFiles = new LinkedHashMap<>();
        boolean includesBackend;
        boolean includesFrontend;
        boolean includesSql;
    }
}
