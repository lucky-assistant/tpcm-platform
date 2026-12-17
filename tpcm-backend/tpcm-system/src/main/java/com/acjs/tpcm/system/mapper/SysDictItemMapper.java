package com.acjs.tpcm.system.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.acjs.tpcm.system.domain.entity.SysDictItem;
import org.apache.ibatis.annotations.Mapper;

/**
 * 数据字典数据项持久化 Mapper
 */
@Mapper
public interface SysDictItemMapper extends BaseMapper<SysDictItem> {
}
