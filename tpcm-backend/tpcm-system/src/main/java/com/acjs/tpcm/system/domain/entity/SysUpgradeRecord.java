package com.acjs.tpcm.system.domain.entity;

import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.acjs.tpcm.framework.orm.BaseEntity;

import java.time.LocalDateTime;

/**
 * 系统版本升级包与执行记录表实体 (对应表 sys_upgrade_record)
 */
@TableName("sys_upgrade_record")
public class SysUpgradeRecord extends BaseEntity {

    /** 目标升级版本号 */
    private String versionNo;

    /** 升级前系统版本号 */
    private String previousVersion;

    /** 上传的原始升级包文件名 */
    private String packageName;

    /** 升级包服务端存储路径 */
    private String packagePath;

    /** 升级包文件字节大小 */
    private Long packageSize;

    /** 摘要校验算法（默认 SHA-256） */
    private String checksumAlg;

    /** 升级包摘要校验值 */
    private String checksumValue;

    /** 是否包含后端 JAR 产物（1-是，0-否） */
    private Integer includesBackend;

    /** 是否包含前端 dist 产物（1-是，0-否） */
    private Integer includesFrontend;

    /** 是否包含增量 SQL 脚本（1-是，0-否） */
    private Integer includesSql;

    /** 版本变更说明 */
    private String releaseNotes;

    /** 升级执行状态（READY / UPGRADING / SUCCESS / FAILED / AUTO_ROLLED_BACK / ROLLED_BACK） */
    private String upgradeStatus;

    /** 升级前备份快照目录路径 */
    private String backupDir;

    /** 是否允许回退上一版（1-可回退，仅最近一次成功升级有效；0-不可回退） */
    private Integer rollbackAvailable;

    /** 升级或回退执行日志摘要 */
    private String execLog;

    /** 升级开始执行时间 */
    private LocalDateTime execTime;

    /** 升级或回退完成时间 */
    private LocalDateTime finishTime;

    /** 逻辑删除标识（0-未删除，删除时写入自身主键 ID） */
    @TableLogic(value = "0", delval = "id")
    private Long deletedId;

    public String getVersionNo() {
        return versionNo;
    }

    public void setVersionNo(String versionNo) {
        this.versionNo = versionNo;
    }

    public String getPreviousVersion() {
        return previousVersion;
    }

    public void setPreviousVersion(String previousVersion) {
        this.previousVersion = previousVersion;
    }

    public String getPackageName() {
        return packageName;
    }

    public void setPackageName(String packageName) {
        this.packageName = packageName;
    }

    public String getPackagePath() {
        return packagePath;
    }

    public void setPackagePath(String packagePath) {
        this.packagePath = packagePath;
    }

    public Long getPackageSize() {
        return packageSize;
    }

    public void setPackageSize(Long packageSize) {
        this.packageSize = packageSize;
    }

    public String getChecksumAlg() {
        return checksumAlg;
    }

    public void setChecksumAlg(String checksumAlg) {
        this.checksumAlg = checksumAlg;
    }

    public String getChecksumValue() {
        return checksumValue;
    }

    public void setChecksumValue(String checksumValue) {
        this.checksumValue = checksumValue;
    }

    public Integer getIncludesBackend() {
        return includesBackend;
    }

    public void setIncludesBackend(Integer includesBackend) {
        this.includesBackend = includesBackend;
    }

    public Integer getIncludesFrontend() {
        return includesFrontend;
    }

    public void setIncludesFrontend(Integer includesFrontend) {
        this.includesFrontend = includesFrontend;
    }

    public Integer getIncludesSql() {
        return includesSql;
    }

    public void setIncludesSql(Integer includesSql) {
        this.includesSql = includesSql;
    }

    public String getReleaseNotes() {
        return releaseNotes;
    }

    public void setReleaseNotes(String releaseNotes) {
        this.releaseNotes = releaseNotes;
    }

    public String getUpgradeStatus() {
        return upgradeStatus;
    }

    public void setUpgradeStatus(String upgradeStatus) {
        this.upgradeStatus = upgradeStatus;
    }

    public String getBackupDir() {
        return backupDir;
    }

    public void setBackupDir(String backupDir) {
        this.backupDir = backupDir;
    }

    public Integer getRollbackAvailable() {
        return rollbackAvailable;
    }

    public void setRollbackAvailable(Integer rollbackAvailable) {
        this.rollbackAvailable = rollbackAvailable;
    }

    public String getExecLog() {
        return execLog;
    }

    public void setExecLog(String execLog) {
        this.execLog = execLog;
    }

    public LocalDateTime getExecTime() {
        return execTime;
    }

    public void setExecTime(LocalDateTime execTime) {
        this.execTime = execTime;
    }

    public LocalDateTime getFinishTime() {
        return finishTime;
    }

    public void setFinishTime(LocalDateTime finishTime) {
        this.finishTime = finishTime;
    }

    public Long getDeletedId() {
        return deletedId;
    }

    public void setDeletedId(Long deletedId) {
        this.deletedId = deletedId;
    }
}
