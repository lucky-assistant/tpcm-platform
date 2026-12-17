package com.acjs.tpcm.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.acjs.tpcm.system.domain.entity.SysRole;
import org.apache.ibatis.annotations.Mapper;

/**
 * 系统角色信息持久化 Mapper
 */
@Mapper
public interface SysRoleMapper extends BaseMapper<SysRole> {
}
