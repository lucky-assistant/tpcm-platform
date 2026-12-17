package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.orm.TransactionUtils;
import com.acjs.tpcm.system.domain.dto.DictItemSaveDTO;
import com.acjs.tpcm.system.domain.dto.DictTypeSaveDTO;
import com.acjs.tpcm.system.domain.entity.SysDictItem;
import com.acjs.tpcm.system.domain.entity.SysDictType;
import com.acjs.tpcm.system.mapper.SysDictItemMapper;
import com.acjs.tpcm.system.mapper.SysDictTypeMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 数据字典类型与字典项管理服务
 * <p>
 * 缓存策略：启用态字典项按 {@code tpcm:dict:{dictCode}} 缓存在 Redis（6 小时 TTL），
 * 增删改操作均在事务提交后清理对应缓存键；全站核心枚举字典受内置保护，不允许删除或修改编码。
 * </p>
 */
@Service
public class SysDictService {

    /** 全站页面与审计报表强依赖的系统内置字典编码，禁止删除或修改编码 */
    public static final Set<String> BUILTIN_DICT_CODES = Set.of(
            "sys_common_status",
            "sys_exec_result",
            "sys_audit_action",
            "sys_login_event"
    );

    private static final String DICT_CACHE_PREFIX = "tpcm:dict:";

    private final SysDictTypeMapper dictTypeMapper;
    private final SysDictItemMapper dictItemMapper;
    private final RedisUtils redisUtils;

    public SysDictService(
            SysDictTypeMapper dictTypeMapper,
            SysDictItemMapper dictItemMapper,
            RedisUtils redisUtils) {
        this.dictTypeMapper = dictTypeMapper;
        this.dictItemMapper = dictItemMapper;
        this.redisUtils = redisUtils;
    }

    /**
     * 查询字典类型目录（支持按字典编码或名称模糊检索）。
     */
    public List<SysDictType> listDictTypes(String keyword) {
        LambdaQueryWrapper<SysDictType> wrapper = new LambdaQueryWrapper<>();
        if (keyword != null && !keyword.isBlank()) {
            String kw = keyword.trim();
            String kwLower = kw.toLowerCase(Locale.ROOT);
            wrapper.and(w -> w.like(SysDictType::getDictCode, kwLower).or().like(SysDictType::getDictName, kw));
        }
        wrapper.orderByAsc(SysDictType::getId);
        return dictTypeMapper.selectList(wrapper);
    }

    /**
     * 新增或修改字典类型，并在事务提交后清理对应 Redis 缓存。
     * <p>
     * 业务规则：字典编码归一化为小写且未删除范围内唯一；系统内置字典禁止修改编码；
     * 自定义字典变更编码时同步更新其下字典项的 {@code dict_code} 并清理新旧两个缓存键。
     * </p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void saveDictType(DictTypeSaveDTO dto) {
        String code = dto.getDictCode().trim().toLowerCase(Locale.ROOT);
        SysDictType existing = findDictTypeByCode(code);

        String oldCodeToEvict = (dto.getId() == null)
                ? createDictType(dto, code, existing)
                : updateDictType(dto, code, existing);

        TransactionUtils.afterCommit(() -> {
            if (oldCodeToEvict != null) {
                redisUtils.delete(DICT_CACHE_PREFIX + oldCodeToEvict);
            }
            redisUtils.delete(DICT_CACHE_PREFIX + code);
        });
    }

    /**
     * 删除字典类型（逻辑删除主表），并在事务提交后清理缓存。
     * <p>
     * 防误删保护：
     * 1. 系统内置核心字典（{@link #BUILTIN_DICT_CODES}）禁止删除；
     * 2. 自定义字典类型下若仍存在字典项，需先删除数据项后再删除主类型，避免误删清空子项。
     * </p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteDictType(Long id) {
        SysDictType type = dictTypeMapper.selectById(id);
        if (type == null) {
            return;
        }
        String code = type.getDictCode() == null ? "" : type.getDictCode().trim().toLowerCase(Locale.ROOT);
        if (BUILTIN_DICT_CODES.contains(code)) {
            throw new BizException("系统内置字典 [" + type.getDictName() + "] 不允许删除");
        }
        long itemCount = dictItemMapper.selectCount(new LambdaQueryWrapper<SysDictItem>()
                .eq(SysDictItem::getDictCode, type.getDictCode()));
        if (itemCount > 0) {
            throw new BizException("该字典类型下仍存在 " + itemCount + " 个数据项，请先删除数据项后再删除");
        }
        dictTypeMapper.deleteById(id);
        String codeToEvict = type.getDictCode();
        TransactionUtils.afterCommit(() -> redisUtils.delete(DICT_CACHE_PREFIX + codeToEvict));
    }

    /**
     * 管理端查询指定字典编码下的全量数据项（含停用项，按排序号与 ID 升序）。
     */
    public List<SysDictItem> listItemsByCodeForManage(String dictCode) {
        String cleanCode = dictCode == null ? "" : dictCode.trim().toLowerCase(Locale.ROOT);
        return dictItemMapper.selectList(new LambdaQueryWrapper<SysDictItem>()
                .eq(SysDictItem::getDictCode, cleanCode)
                .orderByAsc(SysDictItem::getSortOrder)
                .orderByAsc(SysDictItem::getId));
    }

    /**
     * 业务侧读取指定字典编码下所有启用状态的数据项（优先走 Redis 缓存，回源时校验父字典类型启用态）。
     */
    public List<SysDictItem> listEnabledItemsByCode(String dictCode) {
        if (dictCode == null || dictCode.isBlank()) {
            return Collections.emptyList();
        }
        String cleanCode = dictCode.trim().toLowerCase(Locale.ROOT);
        String cachedJson = redisUtils.getString(DICT_CACHE_PREFIX + cleanCode);
        if (cachedJson != null) {
            return JsonUtils.parseList(cachedJson, SysDictItem.class);
        }
        SysDictType dictType = findEnabledDictTypeByCode(cleanCode);
        if (dictType == null) {
            return Collections.emptyList();
        }
        List<SysDictItem> list = dictItemMapper.selectList(new LambdaQueryWrapper<SysDictItem>()
                .eq(SysDictItem::getDictCode, cleanCode)
                .eq(SysDictItem::getStatusFlag, 1)
                .orderByAsc(SysDictItem::getSortOrder)
                .orderByAsc(SysDictItem::getId));
        redisUtils.set(DICT_CACHE_PREFIX + cleanCode, JsonUtils.toJson(list), Duration.ofHours(6));
        return list;
    }

    /**
     * 获取指定字典编码的 {@code itemValue -> itemLabel} 映射（走单次 Redis 缓存，适合报表导出批量翻译）。
     */
    public Map<String, String> mapEnabledItemLabels(String dictCode) {
        List<SysDictItem> items = listEnabledItemsByCode(dictCode);
        if (items.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> labelMap = new LinkedHashMap<>(items.size());
        for (SysDictItem item : items) {
            if (item.getItemValue() != null && item.getItemLabel() != null) {
                labelMap.putIfAbsent(item.getItemValue(), item.getItemLabel());
            }
        }
        return labelMap;
    }

    /**
     * 新增或修改字典数据项（校验同一字典内键值唯一，并在事务提交后清理对应字典缓存）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void saveDictItem(DictItemSaveDTO dto) {
        String itemValue = dto.getItemValue().trim();
        String targetDictCode = (dto.getId() == null)
                ? createDictItem(dto, itemValue)
                : updateDictItem(dto, itemValue);
        TransactionUtils.afterCommit(() -> redisUtils.delete(DICT_CACHE_PREFIX + targetDictCode));
    }

    /**
     * 物理删除单条字典数据项，并在事务提交后清理所属字典缓存。
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteDictItem(Long id) {
        SysDictItem item = dictItemMapper.selectById(id);
        if (item != null) {
            dictItemMapper.deleteById(id);
            String codeToEvict = item.getDictCode();
            TransactionUtils.afterCommit(() -> redisUtils.delete(DICT_CACHE_PREFIX + codeToEvict));
        }
    }

    /**
     * 清理全部数据字典 Redis 缓存。
     */
    public void refreshAllCache() {
        redisUtils.deleteByPrefix(DICT_CACHE_PREFIX);
    }

    private String createDictType(DictTypeSaveDTO dto, String code, SysDictType existing) {
        if (existing != null) {
            throw new BizException("字典编码 [" + code + "] 已存在，请勿重复添加");
        }
        SysDictType entity = new SysDictType();
        entity.setDictCode(code);
        entity.setDictName(dto.getDictName().trim());
        entity.setStatusFlag(dto.getStatusFlag() == null ? 1 : dto.getStatusFlag());
        entity.setRemarkText(dto.getRemarkText());
        entity.setDeletedId(0L);
        dictTypeMapper.insert(entity);
        return null;
    }

    private String updateDictType(DictTypeSaveDTO dto, String code, SysDictType existing) {
        SysDictType current = dictTypeMapper.selectById(dto.getId());
        if (current == null) {
            throw new BizException("字典类型不存在");
        }
        String oldCode = current.getDictCode();
        if (BUILTIN_DICT_CODES.contains(oldCode.toLowerCase(Locale.ROOT)) && !oldCode.equalsIgnoreCase(code)) {
            throw new BizException("系统内置字典编码 [" + oldCode + "] 不允许修改");
        }
        if (existing != null && !existing.getId().equals(current.getId())) {
            throw new BizException("字典编码 [" + code + "] 已被占用");
        }
        current.setDictCode(code);
        current.setDictName(dto.getDictName().trim());
        current.setStatusFlag(dto.getStatusFlag() == null ? current.getStatusFlag() : dto.getStatusFlag());
        current.setRemarkText(dto.getRemarkText());
        dictTypeMapper.updateById(current);

        if (!oldCode.equals(code)) {
            dictItemMapper.update(null, new LambdaUpdateWrapper<SysDictItem>()
                    .eq(SysDictItem::getDictCode, oldCode)
                    .set(SysDictItem::getDictCode, code));
            return oldCode;
        }
        return null;
    }

    private String createDictItem(DictItemSaveDTO dto, String itemValue) {
        String targetDictCode = dto.getDictCode().trim().toLowerCase(Locale.ROOT);
        long typeCount = dictTypeMapper.selectCount(new LambdaQueryWrapper<SysDictType>()
                .eq(SysDictType::getDictCode, targetDictCode));
        if (typeCount <= 0) {
            throw new BizException("所属字典类型 [" + targetDictCode + "] 不存在");
        }
        long dupCount = dictItemMapper.selectCount(new LambdaQueryWrapper<SysDictItem>()
                .eq(SysDictItem::getDictCode, targetDictCode)
                .eq(SysDictItem::getItemValue, itemValue));
        if (dupCount > 0) {
            throw new BizException("字典 [" + targetDictCode + "] 下已存在键值 [" + itemValue + "]");
        }
        SysDictItem item = new SysDictItem();
        item.setDictCode(targetDictCode);
        item.setItemLabel(dto.getItemLabel().trim());
        item.setItemValue(itemValue);
        item.setTagStyle(dto.getTagStyle());
        item.setSortOrder(dto.getSortOrder() == null ? 1 : dto.getSortOrder());
        item.setStatusFlag(dto.getStatusFlag() == null ? 1 : dto.getStatusFlag());
        item.setRemarkText(dto.getRemarkText());
        dictItemMapper.insert(item);
        return targetDictCode;
    }

    private String updateDictItem(DictItemSaveDTO dto, String itemValue) {
        SysDictItem current = dictItemMapper.selectById(dto.getId());
        if (current == null) {
            throw new BizException("字典数据项不存在");
        }
        String targetDictCode = current.getDictCode();
        long dupCount = dictItemMapper.selectCount(new LambdaQueryWrapper<SysDictItem>()
                .eq(SysDictItem::getDictCode, targetDictCode)
                .eq(SysDictItem::getItemValue, itemValue)
                .ne(SysDictItem::getId, current.getId()));
        if (dupCount > 0) {
            throw new BizException("字典 [" + targetDictCode + "] 下已存在键值 [" + itemValue + "]");
        }
        current.setItemLabel(dto.getItemLabel().trim());
        current.setItemValue(itemValue);
        current.setTagStyle(dto.getTagStyle());
        current.setSortOrder(dto.getSortOrder());
        current.setStatusFlag(dto.getStatusFlag());
        current.setRemarkText(dto.getRemarkText());
        dictItemMapper.updateById(current);
        return targetDictCode;
    }

    /** 按唯一索引列 dict_code（结合逻辑删除）查询字典类型 */
    private SysDictType findDictTypeByCode(String normalizedCode) {
        return dictTypeMapper.selectOne(new LambdaQueryWrapper<SysDictType>()
                .eq(SysDictType::getDictCode, normalizedCode));
    }

    /** 按唯一索引列 dict_code 查询启用状态的字典类型 */
    private SysDictType findEnabledDictTypeByCode(String normalizedCode) {
        return dictTypeMapper.selectOne(new LambdaQueryWrapper<SysDictType>()
                .eq(SysDictType::getDictCode, normalizedCode)
                .eq(SysDictType::getStatusFlag, 1));
    }
}
