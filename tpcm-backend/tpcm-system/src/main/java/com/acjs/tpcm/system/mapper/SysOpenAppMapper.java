package com.acjs.tpcm.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.acjs.tpcm.system.domain.entity.SysOpenApp;
import org.apache.ibatis.annotations.Mapper;

/**
 * 第三方接入应用凭证持久化 Mapper
 */
@Mapper
public interface SysOpenAppMapper extends BaseMapper<SysOpenApp> {
}
