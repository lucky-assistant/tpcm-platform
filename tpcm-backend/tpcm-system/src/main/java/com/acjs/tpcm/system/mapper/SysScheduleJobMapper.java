package com.acjs.tpcm.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.acjs.tpcm.system.domain.entity.SysScheduleJob;
import org.apache.ibatis.annotations.Mapper;

/**
 * 通用定时任务管理表持久化 Mapper
 */
@Mapper
public interface SysScheduleJobMapper extends BaseMapper<SysScheduleJob> {
}
