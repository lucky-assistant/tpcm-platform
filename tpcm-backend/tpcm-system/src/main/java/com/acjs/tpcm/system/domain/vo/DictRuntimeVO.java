package com.acjs.tpcm.system.domain.vo;

import com.acjs.tpcm.system.domain.entity.SysDictItem;

import java.util.Collections;
import java.util.List;

/**
 * 数据字典运行时快照（单次查询同时支撑表单选值与历史回显翻译）。
 */
public record DictRuntimeVO(
        String dictCode,
        boolean typeEnabled,
        List<SysDictItem> items
) {
    public DictRuntimeVO {
        items = (items == null) ? Collections.emptyList() : items;
    }
}
