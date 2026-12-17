package com.acjs.tpcm.system.domain.vo;

import com.acjs.tpcm.system.domain.entity.SysUpgradeRecord;

import java.util.List;

/**
 * 系统升级管理总览视图
 */
public record UpgradeOverviewVO(
        String currentVersion,
        SysUpgradeRecord rollbackCandidate,
        List<SysUpgradeRecord> records) {
}
