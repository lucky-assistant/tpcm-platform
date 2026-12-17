package com.acjs.tpcm.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.acjs.tpcm.system.domain.entity.SysDictType;
import org.apache.ibatis.annotations.Mapper;

/**
 * 数据字典类型持久化 Mapper
 */
@Mapper
public interface SysDictTypeMapper extends BaseMapper<SysDictType> {
}
