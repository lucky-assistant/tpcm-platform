package com.acjs.tpcm.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.acjs.tpcm.system.domain.entity.SysUser;
import org.apache.ibatis.annotations.Mapper;

/**
 * 系统用户信息持久化 Mapper
 */
@Mapper
public interface SysUserMapper extends BaseMapper<SysUser> {
}
