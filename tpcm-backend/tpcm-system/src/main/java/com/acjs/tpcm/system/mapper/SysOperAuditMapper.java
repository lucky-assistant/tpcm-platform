package com.acjs.tpcm.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.acjs.tpcm.system.domain.entity.SysOperAudit;
import org.apache.ibatis.annotations.Mapper;

/**
 * 操作审计日志持久化 Mapper
 */
@Mapper
public interface SysOperAuditMapper extends BaseMapper<SysOperAudit> {
}
