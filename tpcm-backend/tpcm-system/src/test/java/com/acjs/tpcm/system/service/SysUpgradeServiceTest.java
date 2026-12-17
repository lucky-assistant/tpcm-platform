package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.system.domain.entity.SysUpgradeRecord;
import com.acjs.tpcm.system.mapper.SysUpgradeRecordMapper;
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
import java.time.Duration;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * {@link SysUpgradeService} 安全与异常清理回归测试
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
    void shouldCleanUpUploadedZipOnBizExceptionPathTraversalOrOversizedManifest() throws Exception {
        // 1. 含路径穿越条目的 ZIP 抛出 BizException 且不能在磁盘残留升级包文件
        ByteArrayOutputStream traversalOut = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(traversalOut)) {
            zos.putNextEntry(new ZipEntry("../evil.sh"));
            zos.write("echo bad".getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        MockMultipartFile traversalZip = new MockMultipartFile(
                "file", "bad_traversal.zip", "application/zip", traversalOut.toByteArray());

        assertThrows(BizException.class, () -> upgradeService.uploadPackage(traversalZip, null));
        try (Stream<Path> files = Files.list(storageDir)) {
            assertEquals(0L, files.count(), "校验失败后必须删除已落盘的非法升级包");
        }

        // 2. manifest.json 超过 1MB 上限时必须拒绝并清理落盘文件
        ByteArrayOutputStream hugeManifestOut = new ByteArrayOutputStream();
        try (ZipOutputStream zos = new ZipOutputStream(hugeManifestOut)) {
            zos.putNextEntry(new ZipEntry("manifest.json"));
            zos.write(("{\"version\":\"2.0.0\",\"pad\":\"" + "A".repeat(1_100_000) + "\"}")
                    .getBytes(StandardCharsets.UTF_8));
            zos.closeEntry();
        }
        MockMultipartFile hugeZip = new MockMultipartFile(
                "file", "huge_manifest.zip", "application/zip", hugeManifestOut.toByteArray());

        BizException ex = assertThrows(BizException.class, () -> upgradeService.uploadPackage(hugeZip, null));
        assertTrue(ex.getMessage().contains("1MB"));
        try (Stream<Path> files = Files.list(storageDir)) {
            assertEquals(0L, files.count(), "manifest 超限拒绝后必须清理磁盘文件");
        }
    }

    @Test
    void shouldRevertUpgradingStatusWhenScriptLaunchFails() throws Exception {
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

        when(upgradeMapper.selectById(99L)).thenReturn(record);
        when(redisUtils.setIfAbsent(eq("tpcm:upgrade:exec-lock"), eq("99"), any(Duration.class))).thenReturn(true);
        when(configService.getValue(eq(SysConfigService.KEY_APP_VERSION), anyString())).thenReturn("1.0.0.0");

        BizException ex = assertThrows(BizException.class, () -> failingLaunchService.executeUpgrade(99L));
        assertTrue(ex.getMessage().contains("simulated launch failure"));

        // 校验两次 update 真实写入的状态值：第 1 次置 UPGRADING，第 2 次必须回滚回 READY 且记录失败原因
        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<SysUpgradeRecord>> wrapperCaptor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(upgradeMapper, times(2)).update(isNull(), wrapperCaptor.capture());
        var firstParams = wrapperCaptor.getAllValues().get(0).getParamNameValuePairs().values();
        var secondParams = wrapperCaptor.getAllValues().get(1).getParamNameValuePairs().values();
        assertTrue(firstParams.contains(SysUpgradeService.STATUS_UPGRADING), "第 1 次更新应写入 UPGRADING");
        assertTrue(secondParams.contains(SysUpgradeService.STATUS_READY), "第 2 次更新必须回滚为原 READY 状态");
        assertTrue(secondParams.stream().anyMatch(v -> String.valueOf(v).contains("simulated launch failure")));
        verify(redisUtils, times(1)).delete("tpcm:upgrade:exec-lock");
    }

    @Test
    void shouldRevertRollbackStatusOnLaunchFailureAndDeleteFileOnDeleteRecord() throws Exception {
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

        SysUpgradeRecord successRecord = new SysUpgradeRecord();
        successRecord.setId(88L);
        successRecord.setVersionNo("2.0.0");
        successRecord.setPreviousVersion("1.0.0.0");
        successRecord.setBackupDir(snapDir.toString());
        successRecord.setUpgradeStatus(SysUpgradeService.STATUS_SUCCESS);
        successRecord.setRollbackAvailable(1);

        when(upgradeMapper.selectById(88L)).thenReturn(successRecord);
        when(redisUtils.setIfAbsent(eq("tpcm:upgrade:exec-lock"), eq("rollback_88"), any(Duration.class))).thenReturn(true);

        BizException ex = assertThrows(BizException.class, () -> failingRollbackService.rollbackUpgrade(88L));
        assertTrue(ex.getMessage().contains("rollback exec failed"));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<SysUpgradeRecord>> captor =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(upgradeMapper, times(2)).update(isNull(), captor.capture());
        assertTrue(captor.getAllValues().get(0).getParamNameValuePairs().values().contains(SysUpgradeService.STATUS_UPGRADING));
        assertTrue(captor.getAllValues().get(1).getParamNameValuePairs().values().contains(SysUpgradeService.STATUS_SUCCESS));
        verify(redisUtils).delete("tpcm:upgrade:exec-lock");

        // deleteRecord 应删除记录并清理磁盘升级包文件
        Path deletablePkg = storageDir.resolve("old_pkg.zip");
        Files.writeString(deletablePkg, "old", StandardCharsets.UTF_8);
        SysUpgradeRecord failedRecord = new SysUpgradeRecord();
        failedRecord.setId(77L);
        failedRecord.setUpgradeStatus(SysUpgradeService.STATUS_FAILED);
        failedRecord.setRollbackAvailable(0);
        failedRecord.setPackagePath(deletablePkg.toString());
        when(upgradeMapper.selectById(77L)).thenReturn(failedRecord);

        upgradeService.deleteRecord(77L);
        verify(upgradeMapper).deleteById(77L);
        assertFalse(Files.exists(deletablePkg), "删除失败记录后应清理磁盘升级包文件");
    }
}
