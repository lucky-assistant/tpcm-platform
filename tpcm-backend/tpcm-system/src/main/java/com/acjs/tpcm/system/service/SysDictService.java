package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.common.utils.StringUtils;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.orm.TransactionUtils;
import com.acjs.tpcm.system.domain.dto.DictItemSaveDTO;
import com.acjs.tpcm.system.domain.dto.DictTypeSaveDTO;
import com.acjs.tpcm.system.domain.entity.SysDictItem;
import com.acjs.tpcm.system.domain.entity.SysDictType;
import com.acjs.tpcm.system.mapper.SysDictItemMapper;
import com.acjs.tpcm.system.mapper.SysDictTypeMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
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
 * 数据字典类型与字典项管理服务。
 * <p>
 * 契约与不变量：
 * 1. 字典编码统一归一化为小写，未逻辑删除范围内唯一；
 * 2. 行级 {@code builtin_flag = 1} 控制防误删与防改码：内置字典类型禁止删除、改码或停用；
 *    内置字典项禁止删除或修改存储键值；人工新增记录强制写入 {@code builtin_flag = 0}，随时允许删除；
 * 3. 核心系统字典（{@link #BUILTIN_DICT_CODES}）的内置数据项额外禁止停用，避免全站状态/审计标签失效；
 *    非核心内置字典（如业务动作目录）的内置数据项允许启停，以支持通过停用下线枚举；
 * 4. 标签样式 {@code tag_style} 属于字典数据项（{@code sys_dict_item}），全站 {@code DictTag} 组件按此渲染语义颜色，
 *    仅允许 Element Plus 支持的五种语义值（{@link #VALID_TAG_STYLES}），空值默认回落为 {@code primary}；
 * 5. 启用态字典项按 {@code tpcm:dict:{dictCode}} 缓存在 Redis（6 小时 TTL），写操作均在事务提交后清理缓存，避免脏读。
 * </p>
 */
@Service
public class SysDictService {

    private static final Logger log = LoggerFactory.getLogger(SysDictService.class);

    /** 全站页面与审计报表强依赖的系统核心内置字典编码（其内置项额外禁止停用） */
    public static final Set<String> BUILTIN_DICT_CODES = Set.of(
            "sys_common_status",
            "sys_exec_result",
            "sys_audit_action",
            "sys_login_event"
    );

    public static final int BUILTIN_YES = 1;
    public static final int BUILTIN_NO = 0;

    /** 前端 DictTag（el-tag type）允许的语义标签颜色白名单 */
    public static final Set<String> VALID_TAG_STYLES = Set.of(
            "primary",
            "success",
            "warning",
            "danger",
            "info"
    );

    public static final String DEFAULT_TAG_STYLE = "primary";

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
     * 副作用：自定义字典修改编码时同步更新其下所有字典项的 {@code dict_code}，并在事务提交后同时清理新旧缓存键。
     * </p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void saveDictType(DictTypeSaveDTO dto) {
        // 一、参数归一化
        String code = normalizeCode(dto.getDictCode());
        String dictName = dto.getDictName().trim();
        SysDictType existingByCode = findDictTypeByCode(code);

        // 二、前置校验与核心写入
        String oldCodeToEvict = (dto.getId() == null)
                ? createDictType(dto, code, dictName, existingByCode)
                : updateDictType(dto, code, dictName, existingByCode);

        // 三、后置动作：事务提交后失效对应字典缓存，避免并发回源写入旧快照
        TransactionUtils.afterCommit(() -> {
            if (oldCodeToEvict != null) {
                evictDictCache(oldCodeToEvict);
            }
            evictDictCache(code);
        });
    }

    /**
     * 删除字典类型（逻辑删除主表），并在事务提交后清理缓存。
     * <p>
     * 幂等语义：目标已不存在时直接返回；内置字典与仍含子项的字典均拒绝删除，防止破坏页面翻译。
     * </p>
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteDictType(Long id) {
        SysDictType type = dictTypeMapper.selectById(id);
        if (type == null) {
            return;
        }
        if (isBuiltinType(type)) {
            throw new BizException("系统内置字典 [" + type.getDictName() + "] 不允许删除");
        }
        long itemCount = dictItemMapper.selectCount(new LambdaQueryWrapper<SysDictItem>()
                .eq(SysDictItem::getDictCode, type.getDictCode()));
        if (itemCount > 0) {
            throw new BizException("该字典类型下仍存在 " + itemCount + " 个数据项，请先删除数据项后再删除");
        }

        dictTypeMapper.deleteById(id);
        String codeToEvict = type.getDictCode();
        TransactionUtils.afterCommit(() -> evictDictCache(codeToEvict));
    }

    /**
     * 管理端查询指定字典编码下的全量数据项（含停用项，按排序号与 ID 升序）。
     */
    public List<SysDictItem> listItemsByCodeForManage(String dictCode) {
        String cleanCode = normalizeCode(dictCode);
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
        String cleanCode = normalizeCode(dictCode);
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
     * 新增或修改字典数据项，校验同一字典内键值唯一与标签颜色合法性，并在事务提交后清理对应字典缓存。
     */
    @Transactional(rollbackFor = Exception.class)
    public void saveDictItem(DictItemSaveDTO dto) {
        // 一、参数校验与归一化
        String itemLabel = dto.getItemLabel().trim();
        String itemValue = dto.getItemValue().trim();
        String tagStyle = normalizeAndValidateTagStyle(dto.getTagStyle());

        // 二、前置校验与核心写入
        String targetDictCode = (dto.getId() == null)
                ? createDictItem(dto, itemLabel, itemValue, tagStyle)
                : updateDictItem(dto, itemLabel, itemValue, tagStyle);

        // 三、后置动作：事务提交后失效该字典缓存
        TransactionUtils.afterCommit(() -> evictDictCache(targetDictCode));
    }

    /**
     * 物理删除单条字典数据项，并在事务提交后清理所属字典缓存（目标不存在时幂等返回）。
     */
    @Transactional(rollbackFor = Exception.class)
    public void deleteDictItem(Long id) {
        SysDictItem item = dictItemMapper.selectById(id);
        if (item == null) {
            return;
        }
        if (isBuiltinItem(item)) {
            throw new BizException("内置字典项 [" + item.getItemLabel() + "] 不允许删除");
        }
        dictItemMapper.deleteById(id);
        String codeToEvict = item.getDictCode();
        TransactionUtils.afterCommit(() -> evictDictCache(codeToEvict));
    }

    /**
     * 清理全部数据字典 Redis 缓存。
     */
    public void refreshAllCache() {
        redisUtils.deleteByPrefix(DICT_CACHE_PREFIX);
        log.info("已全量清理数据字典 Redis 缓存 prefix={}", DICT_CACHE_PREFIX);
    }

    /**
     * 归一化并校验字典项标签样式，防止非法颜色值落库导致前端 DictTag 渲染回退异常。
     */
    static String normalizeAndValidateTagStyle(String rawStyle) {
        if (rawStyle == null || rawStyle.isBlank()) {
            return DEFAULT_TAG_STYLE;
        }
        String normalized = rawStyle.trim().toLowerCase(Locale.ROOT);
        if (!VALID_TAG_STYLES.contains(normalized)) {
            throw new BizException("标签颜色样式非法 [" + rawStyle + "]，仅支持 primary / success / warning / danger / info");
        }
        return normalized;
    }

    private String createDictType(DictTypeSaveDTO dto, String code, String dictName, SysDictType existing) {
        if (existing != null) {
            throw new BizException("字典编码 [" + code + "] 已存在，请勿重复添加");
        }
        SysDictType entity = new SysDictType();
        entity.setDictCode(code);
        entity.setDictName(dictName);
        entity.setStatusFlag(dto.getStatusFlag() == null ? 1 : dto.getStatusFlag());
        // 页面人工新增一律标为自定义，确保可随时修正或删除
        entity.setBuiltinFlag(BUILTIN_NO);
        entity.setRemarkText(StringUtils.trimToNull(dto.getRemarkText()));
        entity.setDeletedId(0L);
        dictTypeMapper.insert(entity);
        return null;
    }

    private String updateDictType(DictTypeSaveDTO dto, String code, String dictName, SysDictType existing) {
        SysDictType current = dictTypeMapper.selectById(dto.getId());
        if (current == null) {
            throw new BizException("字典类型不存在");
        }
        String oldCode = current.getDictCode();
        if (isBuiltinType(current)) {
            if (!oldCode.equalsIgnoreCase(code)) {
                throw new BizException("系统内置字典编码 [" + oldCode + "] 不允许修改");
            }
            if (dto.getStatusFlag() != null && dto.getStatusFlag() == 0) {
                throw new BizException("系统内置字典 [" + current.getDictName() + "] 不允许停用");
            }
        }
        if (existing != null && !existing.getId().equals(current.getId())) {
            throw new BizException("字典编码 [" + code + "] 已被占用");
        }
        current.setDictCode(code);
        current.setDictName(dictName);
        current.setStatusFlag(dto.getStatusFlag() == null ? current.getStatusFlag() : dto.getStatusFlag());
        current.setRemarkText(StringUtils.trimToNull(dto.getRemarkText()));
        dictTypeMapper.updateById(current);

        if (!oldCode.equals(code)) {
            dictItemMapper.update(null, new LambdaUpdateWrapper<SysDictItem>()
                    .eq(SysDictItem::getDictCode, oldCode)
                    .set(SysDictItem::getDictCode, code));
            return oldCode;
        }
        return null;
    }

    private String createDictItem(DictItemSaveDTO dto, String itemLabel, String itemValue, String tagStyle) {
        String targetDictCode = normalizeCode(dto.getDictCode());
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
        item.setItemLabel(itemLabel);
        item.setItemValue(itemValue);
        item.setTagStyle(tagStyle);
        item.setSortOrder(dto.getSortOrder() == null ? 1 : dto.getSortOrder());
        item.setStatusFlag(dto.getStatusFlag() == null ? 1 : dto.getStatusFlag());
        // 人工新增的字典项强制标为自定义，即使挂在内置字典下也允许删除
        item.setBuiltinFlag(BUILTIN_NO);
        item.setRemarkText(StringUtils.trimToNull(dto.getRemarkText()));
        dictItemMapper.insert(item);
        return targetDictCode;
    }

    private String updateDictItem(DictItemSaveDTO dto, String itemLabel, String itemValue, String tagStyle) {
        SysDictItem current = dictItemMapper.selectById(dto.getId());
        if (current == null) {
            throw new BizException("字典数据项不存在");
        }
        String targetDictCode = current.getDictCode();
        if (isBuiltinItem(current)) {
            if (!current.getItemValue().equals(itemValue)) {
                throw new BizException("内置字典项 [" + current.getItemLabel() + "] 的存储键值不允许修改");
            }
            if (isSystemCoreDict(targetDictCode) && dto.getStatusFlag() != null && dto.getStatusFlag() == 0) {
                throw new BizException("系统核心内置字典项 [" + current.getItemLabel() + "] 不允许停用");
            }
        }
        long dupCount = dictItemMapper.selectCount(new LambdaQueryWrapper<SysDictItem>()
                .eq(SysDictItem::getDictCode, targetDictCode)
                .eq(SysDictItem::getItemValue, itemValue)
                .ne(SysDictItem::getId, current.getId()));
        if (dupCount > 0) {
            throw new BizException("字典 [" + targetDictCode + "] 下已存在键值 [" + itemValue + "]");
        }
        current.setItemLabel(itemLabel);
        current.setItemValue(itemValue);
        current.setTagStyle(tagStyle);
        // 避免接口未传排序或状态时把数据库 NOT NULL 字段覆盖成 null
        current.setSortOrder(dto.getSortOrder() == null ? current.getSortOrder() : dto.getSortOrder());
        current.setStatusFlag(dto.getStatusFlag() == null ? current.getStatusFlag() : dto.getStatusFlag());
        current.setRemarkText(StringUtils.trimToNull(dto.getRemarkText()));
        dictItemMapper.updateById(current);
        return targetDictCode;
    }

    private void evictDictCache(String dictCode) {
        if (dictCode == null || dictCode.isBlank()) {
            return;
        }
        redisUtils.delete(DICT_CACHE_PREFIX + dictCode);
    }

    private static String normalizeCode(String rawCode) {
        return rawCode == null ? "" : rawCode.trim().toLowerCase(Locale.ROOT);
    }

    private static boolean isSystemCoreDict(String dictCode) {
        return BUILTIN_DICT_CODES.contains(normalizeCode(dictCode));
    }

    private static boolean isBuiltinType(SysDictType type) {
        return type != null
                && ((type.getBuiltinFlag() != null && type.getBuiltinFlag() == BUILTIN_YES)
                || isSystemCoreDict(type.getDictCode()));
    }

    private static boolean isBuiltinItem(SysDictItem item) {
        return item != null && item.getBuiltinFlag() != null && item.getBuiltinFlag() == BUILTIN_YES;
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
