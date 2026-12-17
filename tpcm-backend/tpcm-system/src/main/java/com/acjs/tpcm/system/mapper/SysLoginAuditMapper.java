package com.acjs.tpcm.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.acjs.tpcm.system.domain.entity.SysLoginAudit;
import org.apache.ibatis.annotations.Mapper;

/**
 * 登录安全审计日志持久化 Mapper
 */
@Mapper
public interface SysLoginAuditMapper extends BaseMapper<SysLoginAudit> {
}
