package com.acjs.tpcm.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.acjs.tpcm.system.domain.entity.SysUserRole;
import org.apache.ibatis.annotations.Mapper;

/**
 * 用户与角色关联持久化 Mapper
 */
@Mapper
public interface SysUserRoleMapper extends BaseMapper<SysUserRole> {
}
