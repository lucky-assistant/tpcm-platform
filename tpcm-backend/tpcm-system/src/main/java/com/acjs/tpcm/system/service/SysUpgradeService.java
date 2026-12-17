package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.orm.TransactionUtils;
import com.acjs.tpcm.system.domain.entity.SysUpgradeRecord;
import com.acjs.tpcm.system.domain.vo.UpgradeOverviewVO;
import com.acjs.tpcm.system.mapper.SysUpgradeRecordMapper;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 平台版本升级管理核心服务
 * <p>
 * 职责边界：
 * 1. Java 端负责升级包上传、SHA-256 完整性校验、manifest.json 解析、同版本防重校验与数据库状态管理；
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

    private static final String UPGRADE_LOCK_KEY = "tpcm:upgrade:exec-lock";
    private static final int MAX_MANIFEST_BYTES = 1024 * 1024;
    private static final Pattern SAFE_VERSION_PATTERN = Pattern.compile("^[0-9A-Za-z._-]{1,64}$");

    private final SysUpgradeRecordMapper upgradeMapper;
    private final SysConfigService configService;
    private final RedisUtils redisUtils;
    private final TransactionTemplate transactionTemplate;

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

    public String getCurrentVersion() {
        return configService.getValue(SysConfigService.KEY_APP_VERSION, fallbackVersion);
    }

    public UpgradeOverviewVO getOverview() {
        syncLastScriptResultIfPresent();
        String currentVersion = getCurrentVersion();
        List<SysUpgradeRecord> records = upgradeMapper.selectList(
                new LambdaQueryWrapper<SysUpgradeRecord>()
                        .orderByDesc(SysUpgradeRecord::getCreateTime)
                        .orderByDesc(SysUpgradeRecord::getId));

        SysUpgradeRecord rollbackCandidate = records.stream()
                .filter(r -> STATUS_SUCCESS.equals(r.getUpgradeStatus())
                        && Integer.valueOf(1).equals(r.getRollbackAvailable())
                        && r.getBackupDir() != null
                        && !r.getBackupDir().isBlank())
                .findFirst()
                .orElse(null);

        return new UpgradeOverviewVO(currentVersion, rollbackCandidate, records);
    }

    @Transactional(rollbackFor = Exception.class)
    public SysUpgradeRecord uploadPackage(MultipartFile file, String expectedSha256) {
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
            file.transferTo(savedPath);
            String actualSha256 = computeSha256Hex(savedPath);
            if (expectedSha256 != null && !expectedSha256.isBlank()
                    && !actualSha256.equalsIgnoreCase(expectedSha256.trim())) {
                Files.deleteIfExists(savedPath);
                throw new BizException("升级包 SHA-256 校验失败，文件可能已损坏或被篡改");
            }

            ParsedPackageMeta meta = inspectArchive(savedPath, isTarGz);
            if (meta.version == null || !SAFE_VERSION_PATTERN.matcher(meta.version).matches()) {
                Files.deleteIfExists(savedPath);
                throw new BizException("升级包 manifest.json 缺少合法版本号 (version)");
            }
            if (!meta.includesBackend && !meta.includesFrontend && !meta.includesSql) {
                Files.deleteIfExists(savedPath);
                throw new BizException("升级包内未检测到任何可升级产物（backend/tpcm-admin.jar、frontend/dist 或 sql/upgrade.sql）");
            }

            String currentVersion = getCurrentVersion();
            if (meta.version.equalsIgnoreCase(currentVersion)) {
                Files.deleteIfExists(savedPath);
                throw new BizException("升级包版本 [" + meta.version + "] 与当前运行版本相同，无需重复升级");
            }

            SysUpgradeRecord record = new SysUpgradeRecord();
            record.setVersionNo(meta.version);
            record.setPreviousVersion(currentVersion);
            record.setPackageName(originalName);
            record.setPackagePath(savedPath.toString());
            record.setPackageSize(Files.size(savedPath));
            record.setChecksumAlg("SHA-256");
            record.setChecksumValue(actualSha256);
            record.setIncludesBackend(meta.includesBackend ? 1 : 0);
            record.setIncludesFrontend(meta.includesFrontend ? 1 : 0);
            record.setIncludesSql(meta.includesSql ? 1 : 0);
            record.setReleaseNotes(meta.releaseNotes);
            record.setUpgradeStatus(STATUS_READY);
            record.setRollbackAvailable(0);
            record.setDeletedId(0L);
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
        syncLastScriptResultIfPresent();
        SysUpgradeRecord record = upgradeMapper.selectById(recordId);
        if (record == null) {
            throw new BizException("升级记录不存在");
        }
        if (!STATUS_READY.equals(record.getUpgradeStatus()) && !STATUS_FAILED.equals(record.getUpgradeStatus())) {
            throw new BizException("当前升级包状态为 [" + record.getUpgradeStatus() + "]，不允许重复执行");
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
            // 执行前再次校验 SHA-256，防止文件落盘后被篡改
            String actualSha256 = computeSha256Hex(pkgPath);
            if (!actualSha256.equalsIgnoreCase(record.getChecksumValue())) {
                throw new BizException("升级包落盘校验失败（SHA-256 不匹配），已拒绝执行");
            }

            String targetBackupDir = Paths.get(backupDir, "upg_" + record.getId()).toAbsolutePath().normalize().toString();
            String currentVer = getCurrentVersion();
            upgradeMapper.update(null, new LambdaUpdateWrapper<SysUpgradeRecord>()
                    .eq(SysUpgradeRecord::getId, record.getId())
                    .set(SysUpgradeRecord::getPreviousVersion, currentVer)
                    .set(SysUpgradeRecord::getBackupDir, targetBackupDir)
                    .set(SysUpgradeRecord::getUpgradeStatus, STATUS_UPGRADING)
                    .set(SysUpgradeRecord::getExecTime, LocalDateTime.now())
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
                        "触发升级脚本失败: " + e.getMessage());
            }
            redisUtils.delete(UPGRADE_LOCK_KEY);
            throw (e instanceof BizException be) ? be : new BizException("触发升级脚本失败: " + e.getMessage());
        }
    }

    public void rollbackUpgrade(Long recordId) {
        syncLastScriptResultIfPresent();
        SysUpgradeRecord record = upgradeMapper.selectById(recordId);
        if (record == null) {
            throw new BizException("升级记录不存在");
        }
        if (!STATUS_SUCCESS.equals(record.getUpgradeStatus()) || !Integer.valueOf(1).equals(record.getRollbackAvailable())) {
            throw new BizException("仅允许对最近一次成功升级执行一次回退（该版本不可回退或已回退过）");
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
                    .set(SysUpgradeRecord::getExecLog, "已提交回退指令，正在恢复上一版本备份并重启服务..."));
            markedUpgrading = true;

            launchDetachedScript("rollback",
                    String.valueOf(record.getId()),
                    record.getBackupDir(),
                    record.getPreviousVersion() == null ? fallbackVersion : record.getPreviousVersion());
        } catch (Exception e) {
            if (markedUpgrading) {
                revertUpgradingStatus(record.getId(), originalStatus, originalPrevVersion, originalBackupDir,
                        "触发回退脚本失败: " + e.getMessage());
            }
            redisUtils.delete(UPGRADE_LOCK_KEY);
            throw (e instanceof BizException be) ? be : new BizException("触发回退脚本失败: " + e.getMessage());
        }
    }

    public String getUpgradeLog(Long recordId) {
        syncLastScriptResultIfPresent();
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

    @Transactional(rollbackFor = Exception.class)
    public void deleteRecord(Long recordId) {
        syncLastScriptResultIfPresent();
        SysUpgradeRecord record = upgradeMapper.selectById(recordId);
        if (record == null) {
            return;
        }
        if (STATUS_UPGRADING.equals(record.getUpgradeStatus())) {
            throw new BizException("正在升级中的记录不允许删除");
        }
        if (STATUS_SUCCESS.equals(record.getUpgradeStatus()) && Integer.valueOf(1).equals(record.getRollbackAvailable())) {
            throw new BizException("当前可回退的最新版本记录不允许删除");
        }
        upgradeMapper.deleteById(recordId);
        String packagePath = record.getPackagePath();
        if (packagePath != null && !packagePath.isBlank()) {
            // 物理文件清理延后至数据库事务提交后执行，避免事务回滚时丢失升级包文件
            TransactionUtils.afterCommit(() -> deleteQuietly(Paths.get(packagePath)));
        }
    }

    /**
     * 同步独立运维脚本写回的执行结果文件，更新数据库记录状态与当前系统版本号
     */
    public synchronized void syncLastScriptResultIfPresent() {
        Path resultFile = Paths.get(storageDir, ".last_result");
        if (!Files.exists(resultFile)) {
            return;
        }
        try {
            String raw = Files.readString(resultFile, StandardCharsets.UTF_8).trim();
            if (raw.isEmpty()) {
                return;
            }
            Map<String, Object> data = JsonUtils.parseMap(raw);
            if (data == null || data.get("recordId") == null || data.get("status") == null) {
                return;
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
        } catch (Exception e) {
            log.warn("解析升级结果文件失败: {}", e.getMessage());
        }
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

    private ParsedPackageMeta inspectArchive(Path archivePath, boolean isTarGz) throws IOException {
        ParsedPackageMeta meta = new ParsedPackageMeta();
        if (isTarGz) {
            inspectTarGz(archivePath, meta);
        } else {
            inspectZip(archivePath, meta);
        }
        return meta;
    }

    private void inspectZip(Path zipPath, ParsedPackageMeta meta) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(new BufferedInputStream(Files.newInputStream(zipPath)))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String name = normalizeEntryName(entry.getName());
                if (name.contains("..")) {
                    throw new BizException("检测到非法路径穿越条目: " + entry.getName());
                }
                detectArtifactEntry(name, meta);
                if (!entry.isDirectory() && ("manifest.json".equals(name) || name.endsWith("/manifest.json"))) {
                    String json = readBoundedUtf8(zis, MAX_MANIFEST_BYTES);
                    applyManifestJson(json, meta);
                }
            }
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
            Long recordId, String originalStatus, String originalPrevVersion, String originalBackupDir, String reason) {
        try {
            upgradeMapper.update(null, new LambdaUpdateWrapper<SysUpgradeRecord>()
                    .eq(SysUpgradeRecord::getId, recordId)
                    .set(SysUpgradeRecord::getUpgradeStatus, originalStatus)
                    .set(SysUpgradeRecord::getPreviousVersion, originalPrevVersion)
                    .set(SysUpgradeRecord::getBackupDir, originalBackupDir)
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

    /**
     * 轻量纯 JDK 解析 POSIX tar.gz（零额外第三方压缩库依赖，防御路径穿越）
     */
    private void inspectTarGz(Path tarGzPath, ParsedPackageMeta meta) throws IOException {
        try (InputStream fis = new BufferedInputStream(Files.newInputStream(tarGzPath));
             GZIPInputStream gis = new GZIPInputStream(fis)) {
            byte[] header = new byte[512];
            while (readFully(gis, header) == 512) {
                if (isAllZero(header)) {
                    break;
                }
                String rawName = readTarString(header, 0, 100);
                String prefix = readTarString(header, 345, 155);
                String fullName = prefix.isEmpty() ? rawName : (prefix + "/" + rawName);
                long size = parseTarOctal(header, 124, 12);
                byte typeFlag = header[156];

                String name = normalizeEntryName(fullName);
                if (name.contains("..")) {
                    throw new BizException("检测到非法路径穿越条目: " + fullName);
                }
                detectArtifactEntry(name, meta);

                boolean isManifest = (typeFlag == 0 || typeFlag == '0')
                        && ("manifest.json".equals(name) || name.endsWith("/manifest.json"))
                        && size > 0 && size <= 1024 * 1024;
                if (isManifest) {
                    byte[] content = new byte[(int) size];
                    if (readFully(gis, content) != size) {
                        throw new BizException("读取 manifest.json 内容不完整");
                    }
                    applyManifestJson(new String(content, StandardCharsets.UTF_8), meta);
                } else if (size > 0) {
                    skipFully(gis, size);
                }

                long remainder = size % 512;
                if (remainder != 0) {
                    skipFully(gis, 512 - remainder);
                }
            }
        }
    }

    private void detectArtifactEntry(String name, ParsedPackageMeta meta) {
        if (name.equals("backend/tpcm-admin.jar") || name.endsWith("/backend/tpcm-admin.jar")) {
            meta.includesBackend = true;
        }
        if (name.startsWith("frontend/dist/") || name.contains("/frontend/dist/")) {
            meta.includesFrontend = true;
        }
        if (name.equals("sql/upgrade.sql") || name.endsWith("/sql/upgrade.sql")) {
            meta.includesSql = true;
        }
    }

    private void applyManifestJson(String json, ParsedPackageMeta meta) {
        Map<String, Object> map = JsonUtils.parseMap(json);
        if (map == null) {
            return;
        }
        if (map.get("version") != null) {
            meta.version = String.valueOf(map.get("version")).trim();
        }
        if (map.get("releaseNotes") != null) {
            meta.releaseNotes = String.valueOf(map.get("releaseNotes")).trim();
        }
    }

    private String normalizeEntryName(String raw) {
        String s = raw == null ? "" : raw.replace('\\', '/').trim();
        while (s.startsWith("./")) {
            s = s.substring(2);
        }
        while (s.startsWith("/")) {
            s = s.substring(1);
        }
        return s;
    }

    private int readFully(InputStream in, byte[] buf) throws IOException {
        int off = 0;
        while (off < buf.length) {
            int n = in.read(buf, off, buf.length - off);
            if (n < 0) {
                break;
            }
            off += n;
        }
        return off;
    }

    private void skipFully(InputStream in, long bytes) throws IOException {
        long remaining = bytes;
        byte[] skipBuf = new byte[4096];
        while (remaining > 0) {
            int n = in.read(skipBuf, 0, (int) Math.min(skipBuf.length, remaining));
            if (n < 0) {
                break;
            }
            remaining -= n;
        }
    }

    private boolean isAllZero(byte[] buf) {
        for (byte b : buf) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }

    private String readTarString(byte[] buf, int offset, int length) {
        int end = offset;
        int limit = offset + length;
        while (end < limit && buf[end] != 0) {
            end++;
        }
        return new String(buf, offset, end - offset, StandardCharsets.UTF_8).trim();
    }

    private long parseTarOctal(byte[] buf, int offset, int length) {
        String s = readTarString(buf, offset, length);
        if (s.isEmpty()) {
            return 0L;
        }
        return Long.parseLong(s, 8);
    }

    private static class ParsedPackageMeta {
        String version;
        String releaseNotes = "";
        boolean includesBackend;
        boolean includesFrontend;
        boolean includesSql;
    }
}
