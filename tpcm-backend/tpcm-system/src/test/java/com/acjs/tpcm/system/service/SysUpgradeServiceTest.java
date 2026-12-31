package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.system.domain.entity.SysUpgradeRecord;
import com.acjs.tpcm.system.domain.vo.UpgradeOverviewVO;
import com.acjs.tpcm.system.mapper.SysUpgradeRecordMapper;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * {@link SysUpgradeService} 自动摘要校验、状态机收口、物理删除边界与超时自愈回归测试
 */
@ExtendWith(MockitoExtension.class)
class SysUpgradeServiceTest {

    @Mock
    private SysUpgradeRecordMapper upgradeMapper;
    @Mock
    private SysConfigService configService;
    @Mock
    private RedisUtils redisUtils;

    @TempDir
    Path tempDir;

    private Path storageDir;
    private Path backupDir;
    private SysUpgradeService upgradeService;

    @BeforeAll
    static void initMybatisLambdaCache() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), SysUpgradeRecord.class);
    }

    @BeforeEach
    void setUp() throws Exception {
        storageDir = tempDir.resolve("upgrades");
        backupDir = tempDir.resolve("backups");
        Files.createDirectories(storageDir);
        Files.createDirectories(backupDir);

        upgradeService = new SysUpgradeService(upgradeMapper, configService, redisUtils, (TransactionTemplate) null);
        ReflectionTestUtils.setField(upgradeService, "fallbackVersion", "1.0.0.0");
        ReflectionTestUtils.setField(upgradeService, "storageDir", storageDir.toString());
        ReflectionTestUtils.setField(upgradeService, "backupDir", backupDir.toString());
        ReflectionTestUtils.setField(upgradeService, "scriptPath", tempDir.resolve("upgrade.sh").toString());
    }

    @Test
    void shouldAcceptValidZipAndLongPathTarGzWithManifestFileChecksums() throws Exception {
        when(configService.getValue(eq(SysConfigService.KEY_APP_VERSION), anyString())).thenReturn("1.0.0.0");
        when(upgradeMapper.selectCount(any())).thenReturn(0L);

        // 1. 标准 ZIP（含 manifest.json files 逐文件 SHA-256）
        byte[] jarBytes = "fake-jar-bytes".getBytes(StandardCharsets.UTF_8);
        byte[] zipBytes = buildZip(Map.of(
                "backend/tpcm-admin.jar", jarBytes
        ), buildManifest("1.0.1.0", "ZIP 自动校验", Map.of(
                "backend/tpcm-admin.jar", sha256Hex(jarBytes)
        )));
        MockMultipartFile zipFile = new MockMultipartFile(
                "file", "tpcm-upgrade-1.0.1.0.zip", "application/zip", zipBytes);

        SysUpgradeRecord zipRec = upgradeService.uploadPackage(zipFile);
        assertEquals("1.0.1.0", zipRec.getVersionNo());
        assertEquals(1, zipRec.getIncludesBackend());
        assertEquals(0, zipRec.getIncludesFrontend());
        assertEquals(SysUpgradeService.STATUS_READY, zipRec.getUpgradeStatus());
        assertEquals("SHA-256", zipRec.getChecksumAlg());

        // 2. 含超长路径（>120字符，触发 POSIX PAX 扩展头）的 tar.gz
        String longAsset = "frontend/dist/assets/" + "very-long-frontend-bundle-segment-".repeat(4) + "index.js";
        assertTrue(longAsset.length() > 120);
        byte[] jsBytes = "console.log('ok');".getBytes(StandardCharsets.UTF_8);
        byte[] tarGzBytes = buildTarGz(Map.of(
                longAsset, jsBytes
        ), buildManifest("1.0.2.0", "长路径 tar.gz 自动校验", Map.of(
                longAsset, sha256Hex(jsBytes)
        )));
        MockMultipartFile tarFile = new MockMultipartFile(
                "file", "tpcm-upgrade-1.0.2.0.tar.gz", "application/gzip", tarGzBytes);

        SysUpgradeRecord tarRec = upgradeService.uploadPackage(tarFile);
        assertEquals("1.0.2.0", tarRec.getVersionNo());
        assertEquals(0, tarRec.getIncludesBackend());
        assertEquals(1, tarRec.getIncludesFrontend());
        verify(upgradeMapper, times(2)).insert(any(SysUpgradeRecord.class));
    }

    @Test
    void shouldRejectInvalidPackagesAndCleanDiskFiles() throws Exception {
        // 1. 含路径穿越条目
        ByteArrayOutputStream traversalOut = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(traversalOut)) {
            zos.putNextEntry(new ZipEntry("../evil.sh"));
            zos.write("echo bad".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        assertThrows(BizException.class, () -> upgradeService.uploadPackage(
                new MockMultipartFile("file", "bad_traversal.zip", "application/zip", traversalOut.toByteArray())));
        assertStorageEmpty();

        // 2. manifest.json 超过 1MB
        ByteArrayOutputStream hugeManifestOut = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(hugeManifestOut)) {
            zos.putNextEntry(new ZipEntry("manifest.json"));
            zos.write(("{\"version\":\"2.0.0\",\"pad\":\"" + "A".repeat(1_100_000) + "\"}")
                    .getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        BizException hugeEx = assertThrows(BizException.class, () -> upgradeService.uploadPackage(
                new MockMultipartFile("file", "huge_manifest.zip", "application/zip", hugeManifestOut.toByteArray())));
        assertTrue(hugeEx.getMessage().contains("1MB"));
        assertStorageEmpty();

        // 3. 缺少 files 清单
        byte[] jarBytes = "jar-content".getBytes(StandardCharsets.UTF_8);
        byte[] noFilesZip = buildZip(Map.of("backend/tpcm-admin.jar", jarBytes),
                "{\"version\":\"1.0.3.0\",\"releaseNotes\":\"no files\"}");
        BizException noFilesEx = assertThrows(BizException.class, () -> upgradeService.uploadPackage(
                new MockMultipartFile("file", "no_files.zip", "application/zip", noFilesZip)));
        assertTrue(noFilesEx.getMessage().contains("files"));
        assertStorageEmpty();

        // 4. 单文件摘要不匹配
        byte[] badHashZip = buildZip(Map.of("backend/tpcm-admin.jar", jarBytes),
                buildManifest("1.0.3.0", "tampered", Map.of(
                        "backend/tpcm-admin.jar", "0".repeat(64)
                )));
        BizException badHashEx = assertThrows(BizException.class, () -> upgradeService.uploadPackage(
                new MockMultipartFile("file", "bad_hash.zip", "application/zip", badHashZip)));
        assertTrue(badHashEx.getMessage().contains("摘要不匹配"));
        assertStorageEmpty();

        // 5. 夹带未在清单中登记的关键产物 sql/upgrade.sql
        byte[] sqlBytes = "SELECT 1;".getBytes(StandardCharsets.UTF_8);
        Map<String, byte[]> extraEntries = new LinkedHashMap<>();
        extraEntries.put("backend/tpcm-admin.jar", jarBytes);
        extraEntries.put("sql/upgrade.sql", sqlBytes);
        byte[] extraArtifactZip = buildZip(extraEntries,
                buildManifest("1.0.3.0", "unlisted sql", Map.of(
                        "backend/tpcm-admin.jar", sha256Hex(jarBytes)
                )));
        BizException extraEx = assertThrows(BizException.class, () -> upgradeService.uploadPackage(
                new MockMultipartFile("file", "extra_sql.zip", "application/zip", extraArtifactZip)));
        assertTrue(extraEx.getMessage().contains("未在 manifest.json 登记"));
        assertStorageEmpty();

        // 6. 已有同版本 READY 记录禁止重复上传
        when(configService.getValue(eq(SysConfigService.KEY_APP_VERSION), anyString())).thenReturn("1.0.0.0");
        when(upgradeMapper.selectCount(any())).thenReturn(1L);
        byte[] dupZip = buildZip(Map.of("backend/tpcm-admin.jar", jarBytes),
                buildManifest("1.0.4.0", "dup ready", Map.of(
                        "backend/tpcm-admin.jar", sha256Hex(jarBytes)
                )));
        BizException dupEx = assertThrows(BizException.class, () -> upgradeService.uploadPackage(
                new MockMultipartFile("file", "dup.zip", "application/zip", dupZip)));
        assertTrue(dupEx.getMessage().contains("请勿重复上传"));
        assertStorageEmpty();
    }

    @Test
    void shouldRevertUpgradingStatusWhenScriptLaunchFailsAndBlockSameVersionExecute() throws Exception {
        Path pkgFile = storageDir.resolve("pkg.zip");
        Files.writeString(pkgFile, "dummy-pkg", StandardCharsets.UTF_8);
        String sha256 = upgradeService.computeSha256Hex(pkgFile);

        Path execScript = tempDir.resolve("upgrade.sh");
        Files.writeString(execScript, "#!/bin/sh\nexit 0\n", StandardCharsets.UTF_8);
        assertTrue(execScript.toFile().setExecutable(true));

        SysUpgradeService failingLaunchService = new SysUpgradeService(
                upgradeMapper, configService, redisUtils, (TransactionTemplate) null) {
            @Override
            void launchDetachedScript(String... args) throws java.io.IOException {
                throw new java.io.IOException("simulated launch failure");
            }
        };
        ReflectionTestUtils.setField(failingLaunchService, "fallbackVersion", "1.0.0.0");
        ReflectionTestUtils.setField(failingLaunchService, "storageDir", storageDir.toString());
        ReflectionTestUtils.setField(failingLaunchService, "backupDir", backupDir.toString());
        ReflectionTestUtils.setField(failingLaunchService, "scriptPath", execScript.toString());

        SysUpgradeRecord record = new SysUpgradeRecord();
        record.setId(99L);
        record.setVersionNo("2.0.0");
        record.setPreviousVersion("1.0.0.0");
        record.setPackagePath(pkgFile.toString());
        record.setChecksumValue(sha256);
        record.setUpgradeStatus(SysUpgradeService.STATUS_READY);
        record.setRollbackAvailable(0);

        when(upgradeMapper.selectById(99L)).thenReturn(record);

        // 目标版本与当前运行版本相同时禁止执行升级
        when(configService.getValue(eq(SysConfigService.KEY_APP_VERSION), anyString())).thenReturn("2.0.0");
        BizException sameVerEx = assertThrows(BizException.class, () -> failingLaunchService.executeUpgrade(99L));
        assertTrue(sameVerEx.getMessage().contains("已是当前运行版本"));

        // 拉起脚本失败时必须回滚 UPGRADING 状态并释放锁
        when(configService.getValue(eq(SysConfigService.KEY_APP_VERSION), anyString())).thenReturn("1.0.0.0");
        when(redisUtils.setIfAbsent(eq("tpcm:upgrade:exec-lock"), eq("99"), any(Duration.class))).thenReturn(true);

        BizException ex = assertThrows(BizException.class, () -> failingLaunchService.executeUpgrade(99L));
        assertTrue(ex.getMessage().contains("simulated launch failure"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<SysUpgradeRecord>> wrapperCaptor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(upgradeMapper, times(2)).update(isNull(), wrapperCaptor.capture());
        var firstParams = wrapperCaptor.getAllValues().get(0).getParamNameValuePairs().values();
        var secondParams = wrapperCaptor.getAllValues().get(1).getParamNameValuePairs().values();
        assertTrue(firstParams.contains(SysUpgradeService.STATUS_UPGRADING));
        assertTrue(secondParams.contains(SysUpgradeService.STATUS_READY));
        assertTrue(secondParams.stream().anyMatch(v -> String.valueOf(v).contains("simulated launch failure")));
        verify(redisUtils, times(1)).delete("tpcm:upgrade:exec-lock");
    }

    @Test
    void shouldEnforcePhysicalDeleteWhitelistAndCleanPackageAndLogFiles() throws Exception {
        // 仅允许 READY 与 FAILED 删除；其他 5 种状态全部拒绝
        List<String> blockedStatuses = List.of(
                SysUpgradeService.STATUS_UPGRADING,
                SysUpgradeService.STATUS_SUCCESS,
                SysUpgradeService.STATUS_AUTO_ROLLED_BACK,
                SysUpgradeService.STATUS_ROLLED_BACK,
                SysUpgradeService.STATUS_ROLLBACK_FAILED
        );
        long id = 100L;
        for (String status : blockedStatuses) {
            SysUpgradeRecord rec = new SysUpgradeRecord();
            rec.setId(id);
            rec.setUpgradeStatus(status);
            rec.setRollbackAvailable(SysUpgradeService.STATUS_SUCCESS.equals(status) ? 0 : 0);
            when(upgradeMapper.selectById(id)).thenReturn(rec);
            long finalId = id;
            BizException ex = assertThrows(BizException.class, () -> upgradeService.deleteRecord(finalId));
            assertTrue(ex.getMessage().contains("待升级或升级失败"));
            verify(upgradeMapper, never()).deleteById(finalId);
            id++;
        }

        // FAILED 记录删除后应同步清理包文件与日志文件
        Path failedPkg = storageDir.resolve("failed_pkg.tar.gz");
        Path failedLog = storageDir.resolve("upgrade_77.log");
        Files.writeString(failedPkg, "old", StandardCharsets.UTF_8);
        Files.writeString(failedLog, "log-content", StandardCharsets.UTF_8);

        SysUpgradeRecord failedRecord = new SysUpgradeRecord();
        failedRecord.setId(77L);
        failedRecord.setUpgradeStatus(SysUpgradeService.STATUS_FAILED);
        failedRecord.setPackagePath(failedPkg.toString());
        when(upgradeMapper.selectById(77L)).thenReturn(failedRecord);

        upgradeService.deleteRecord(77L);
        verify(upgradeMapper).deleteById(77L);
        assertFalse(Files.exists(failedPkg), "删除失败记录后应清理磁盘升级包文件");
        assertFalse(Files.exists(failedLog), "删除失败记录后应清理对应升级日志文件");
    }

    @Test
    void shouldHandleRollbackFailedRetryAndOverviewCandidateValidation() throws Exception {
        Path execScript = tempDir.resolve("upgrade.sh");
        Files.writeString(execScript, "#!/bin/sh\nexit 0\n", StandardCharsets.UTF_8);
        assertTrue(execScript.toFile().setExecutable(true));
        Path snapDir = backupDir.resolve("upg_88");
        Files.createDirectories(snapDir);

        SysUpgradeService failingRollbackService = new SysUpgradeService(
                upgradeMapper, configService, redisUtils, (TransactionTemplate) null) {
            @Override
            void launchDetachedScript(String... args) throws java.io.IOException {
                throw new java.io.IOException("rollback exec failed");
            }
        };
        ReflectionTestUtils.setField(failingRollbackService, "fallbackVersion", "1.0.0.0");
        ReflectionTestUtils.setField(failingRollbackService, "storageDir", storageDir.toString());
        ReflectionTestUtils.setField(failingRollbackService, "backupDir", backupDir.toString());
        ReflectionTestUtils.setField(failingRollbackService, "scriptPath", execScript.toString());

        SysUpgradeRecord rbFailedRecord = new SysUpgradeRecord();
        rbFailedRecord.setId(88L);
        rbFailedRecord.setVersionNo("2.0.0");
        rbFailedRecord.setPreviousVersion("1.0.0.0");
        rbFailedRecord.setBackupDir(snapDir.toString());
        rbFailedRecord.setUpgradeStatus(SysUpgradeService.STATUS_ROLLBACK_FAILED);
        rbFailedRecord.setRollbackAvailable(1);

        when(upgradeMapper.selectById(88L)).thenReturn(rbFailedRecord);
        when(configService.getValue(eq(SysConfigService.KEY_APP_VERSION), anyString())).thenReturn("2.0.0");

        // ROLLBACK_FAILED 禁止 executeUpgrade，允许在备份目录存在时重试 rollbackUpgrade
        BizException execEx = assertThrows(BizException.class, () -> failingRollbackService.executeUpgrade(88L));
        assertTrue(execEx.getMessage().contains("ROLLBACK_FAILED"));

        when(redisUtils.setIfAbsent(eq("tpcm:upgrade:exec-lock"), eq("rollback_88"), any(Duration.class))).thenReturn(true);
        BizException rbEx = assertThrows(BizException.class, () -> failingRollbackService.rollbackUpgrade(88L));
        assertTrue(rbEx.getMessage().contains("rollback exec failed"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<SysUpgradeRecord>> captor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(upgradeMapper, times(2)).update(isNull(), captor.capture());
        assertTrue(captor.getAllValues().get(0).getParamNameValuePairs().values().contains(SysUpgradeService.STATUS_UPGRADING));
        assertTrue(captor.getAllValues().get(1).getParamNameValuePairs().values().contains(SysUpgradeService.STATUS_ROLLBACK_FAILED));
        verify(redisUtils).delete("tpcm:upgrade:exec-lock");

        // getOverview 仅当 versionNo == currentVersion 且 backupDir 真实存在时才返回 rollbackCandidate
        SysUpgradeRecord mismatchedVer = new SysUpgradeRecord();
        mismatchedVer.setId(1L);
        mismatchedVer.setVersionNo("1.9.0");
        mismatchedVer.setUpgradeStatus(SysUpgradeService.STATUS_SUCCESS);
        mismatchedVer.setRollbackAvailable(1);
        mismatchedVer.setBackupDir(snapDir.toString());

        SysUpgradeRecord missingBackup = new SysUpgradeRecord();
        missingBackup.setId(2L);
        missingBackup.setVersionNo("2.0.0");
        missingBackup.setUpgradeStatus(SysUpgradeService.STATUS_SUCCESS);
        missingBackup.setRollbackAvailable(1);
        missingBackup.setBackupDir(backupDir.resolve("not_exists").toString());

        when(upgradeMapper.selectList(any())).thenReturn(List.of(mismatchedVer, missingBackup));
        UpgradeOverviewVO noneOverview = upgradeService.getOverview();
        assertNull(noneOverview.rollbackCandidate());

        SysUpgradeRecord validCandidate = new SysUpgradeRecord();
        validCandidate.setId(3L);
        validCandidate.setVersionNo("2.0.0");
        validCandidate.setUpgradeStatus(SysUpgradeService.STATUS_SUCCESS);
        validCandidate.setRollbackAvailable(1);
        validCandidate.setBackupDir(snapDir.toString());
        when(upgradeMapper.selectList(any())).thenReturn(List.of(validCandidate));
        UpgradeOverviewVO okOverview = upgradeService.getOverview();
        assertNotNull(okOverview.rollbackCandidate());
        assertEquals(3L, okOverview.rollbackCandidate().getId());
    }

    @Test
    void shouldRecoverStaleUpgradingRecordWhenNoLockAndNoResultFile() {
        when(redisUtils.getString("tpcm:upgrade:exec-lock")).thenReturn(null);

        SysUpgradeRecord staleUpgrade = new SysUpgradeRecord();
        staleUpgrade.setId(501L);
        staleUpgrade.setVersionNo("1.5.0");
        staleUpgrade.setUpgradeStatus(SysUpgradeService.STATUS_UPGRADING);
        staleUpgrade.setRollbackAvailable(0);
        staleUpgrade.setExecTime(LocalDateTime.now().minusMinutes(20));

        SysUpgradeRecord staleRollback = new SysUpgradeRecord();
        staleRollback.setId(502L);
        staleRollback.setVersionNo("1.4.0");
        staleRollback.setUpgradeStatus(SysUpgradeService.STATUS_UPGRADING);
        staleRollback.setRollbackAvailable(1);
        staleRollback.setExecTime(LocalDateTime.now().minusMinutes(25));

        when(upgradeMapper.selectList(any())).thenReturn(List.of(staleUpgrade, staleRollback));

        upgradeService.recoverStaleUpgradingRecords();

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<SysUpgradeRecord>> captor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(upgradeMapper, times(2)).update(isNull(), captor.capture());
        assertTrue(captor.getAllValues().get(0).getParamNameValuePairs().values().contains(SysUpgradeService.STATUS_FAILED));
        assertTrue(captor.getAllValues().get(1).getParamNameValuePairs().values().contains(SysUpgradeService.STATUS_ROLLBACK_FAILED));
    }

    private void assertStorageEmpty() throws Exception {
        try (Stream<Path> files = Files.list(storageDir)) {
            assertEquals(0L, files.count(), "校验失败后必须删除已落盘的非法升级包");
        }
    }

    private static String sha256Hex(byte[] data) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(data));
    }

    private static String buildManifest(String version, String notes, Map<String, String> files) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"version\":\"").append(version)
                .append("\",\"releaseNotes\":\"").append(notes)
                .append("\",\"checksumAlg\":\"SHA-256\",\"files\":{");
        int i = 0;
        for (Map.Entry<String, String> e : files.entrySet()) {
            if (i++ > 0) sb.append(',');
            sb.append('"').append(e.getKey()).append("\":\"").append(e.getValue()).append('"');
        }
        sb.append("}}");
        return sb.toString();
    }

    private static byte[] buildZip(Map<String, byte[]> files, String manifestJson) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(out)) {
            for (Map.Entry<String, byte[]> entry : files.entrySet()) {
                zos.putNextEntry(new ZipEntry(entry.getKey()));
                zos.write(entry.getValue());
                zos.closeEntry();
            }
            zos.putNextEntry(new ZipEntry("manifest.json"));
            zos.write(manifestJson.getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        return out.toByteArray();
    }

    private static byte[] buildTarGz(Map<String, byte[]> files, String manifestJson) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (GZIPOutputStream gos = new GZIPOutputStream(out);
             TarArchiveOutputStream tos = new TarArchiveOutputStream(gos)) {
            tos.setLongFileMode(TarArchiveOutputStream.LONGFILE_POSIX);
            for (Map.Entry<String, byte[]> entry : files.entrySet()) {
                byte[] content = entry.getValue();
                TarArchiveEntry tarEntry = new TarArchiveEntry(entry.getKey());
                tarEntry.setSize(content.length);
                tos.putArchiveEntry(tarEntry);
                tos.write(content);
                tos.closeArchiveEntry();
            }
            byte[] manifestBytes = manifestJson.getBytes(StandardCharsets.UTF_8);
            TarArchiveEntry manifestEntry = new TarArchiveEntry("manifest.json");
            manifestEntry.setSize(manifestBytes.length);
            tos.putArchiveEntry(manifestEntry);
            tos.write(manifestBytes);
            tos.closeArchiveEntry();
        }
        return out.toByteArray();
    }
}
