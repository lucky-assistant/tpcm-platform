package com.acjs.tpcm.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.acjs.tpcm.system.domain.entity.SysUpgradeRecord;
import org.apache.ibatis.annotations.Mapper;

/**
 * 系统版本升级记录 Mapper
 */
@Mapper
public interface SysUpgradeRecordMapper extends BaseMapper<SysUpgradeRecord> {
}
