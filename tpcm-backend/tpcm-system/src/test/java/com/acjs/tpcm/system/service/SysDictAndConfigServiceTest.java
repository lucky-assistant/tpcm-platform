package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.system.domain.dto.DictItemSaveDTO;
import com.acjs.tpcm.system.domain.dto.DictTypeSaveDTO;
import com.acjs.tpcm.system.domain.dto.OperAuditQueryDTO;
import com.acjs.tpcm.system.domain.dto.SecurityPolicyDTO;
import com.acjs.tpcm.system.domain.entity.SysConfig;
import com.acjs.tpcm.system.domain.entity.SysDictItem;
import com.acjs.tpcm.system.domain.entity.SysDictType;
import com.acjs.tpcm.system.domain.entity.SysOperAudit;
import com.acjs.tpcm.system.domain.vo.DictRuntimeVO;
import com.acjs.tpcm.system.domain.vo.OperAuditExportVO;
import com.acjs.tpcm.system.mapper.SysConfigMapper;
import com.acjs.tpcm.system.mapper.SysDictItemMapper;
import com.acjs.tpcm.system.mapper.SysDictTypeMapper;
import com.acjs.tpcm.system.mapper.SysLoginAuditMapper;
import com.acjs.tpcm.system.mapper.SysOperAuditMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 数据字典防误删保护、审计导出字典翻译与会话双上限策略边界单元测试
 */
@ExtendWith(MockitoExtension.class)
class SysDictAndConfigServiceTest {

    @Mock
    private SysDictTypeMapper dictTypeMapper;
    @Mock
    private SysDictItemMapper dictItemMapper;
    @Mock
    private SysConfigMapper configMapper;
    @Mock
    private SysOperAuditMapper operAuditMapper;
    @Mock
    private SysLoginAuditMapper loginAuditMapper;
    @Mock
    private RedisUtils redisUtils;

    private SysDictService dictService;
    private SysConfigService configService;
    private SysAuditService auditService;

    @BeforeAll
    static void initMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysDictType.class);
        TableInfoHelper.initTableInfo(assistant, SysDictItem.class);
        TableInfoHelper.initTableInfo(assistant, SysConfig.class);
        TableInfoHelper.initTableInfo(assistant, SysOperAudit.class);
    }

    @BeforeEach
    void setUp() {
        dictService = new SysDictService(dictTypeMapper, dictItemMapper, redisUtils);
        configService = new SysConfigService(configMapper, redisUtils);
        auditService = new SysAuditService(operAuditMapper, loginAuditMapper, dictService);
    }

    @Test
    void shouldBlockDeletingBuiltinDictOrNonEmptyCustomDict() {
        SysDictType builtin = new SysDictType();
        builtin.setId(70004L);
        builtin.setDictCode("sys_login_event");
        builtin.setDictName("登录安全事件");
        when(dictTypeMapper.selectById(70004L)).thenReturn(builtin);

        BizException builtinEx = assertThrows(BizException.class, () -> dictService.deleteDictType(70004L));
        assertTrue(builtinEx.getMessage().contains("系统内置字典"));
        verify(dictTypeMapper, never()).deleteById(70004L);

        SysDictType custom = new SysDictType();
        custom.setId(70100L);
        custom.setDictCode("biz_order_type");
        custom.setDictName("订单类型");
        when(dictTypeMapper.selectById(70100L)).thenReturn(custom);
        when(dictItemMapper.selectCount(any())).thenReturn(3L);

        BizException nonEmptyEx = assertThrows(BizException.class, () -> dictService.deleteDictType(70100L));
        assertTrue(nonEmptyEx.getMessage().contains("请先删除数据项后再删除"));
        verify(dictTypeMapper, never()).deleteById(70100L);

        when(dictItemMapper.selectCount(any())).thenReturn(0L);
        assertDoesNotThrow(() -> dictService.deleteDictType(70100L));
        verify(dictTypeMapper).deleteById(70100L);
        verify(redisUtils).delete("tpcm:dict:v2:biz_order_type");
        verify(redisUtils).delete("tpcm:dict:biz_order_type");
    }

    @Test
    void shouldBlockRenamingAnyDictCodeAfterCreation() {
        // 1. 内置字典禁止改码
        SysDictType builtin = new SysDictType();
        builtin.setId(70001L);
        builtin.setDictCode("sys_common_status");
        builtin.setDictName("通用启停状态");
        when(dictTypeMapper.selectById(70001L)).thenReturn(builtin);
        when(dictTypeMapper.selectOne(any())).thenReturn(null);

        DictTypeSaveDTO dto = new DictTypeSaveDTO();
        dto.setId(70001L);
        dto.setDictCode("custom_status");
        dto.setDictName("通用启停状态");

        BizException ex = assertThrows(BizException.class, () -> dictService.saveDictType(dto));
        assertTrue(ex.getMessage().contains("创建后不允许修改"));
        verify(dictTypeMapper, never()).updateById(any(SysDictType.class));

        // 2. 自定义字典同样禁止改码
        SysDictType custom = new SysDictType();
        custom.setId(70101L);
        custom.setDictCode("biz_zone");
        custom.setDictName("业务区域");
        custom.setBuiltinFlag(0);
        when(dictTypeMapper.selectById(70101L)).thenReturn(custom);

        DictTypeSaveDTO customRename = new DictTypeSaveDTO();
        customRename.setId(70101L);
        customRename.setDictCode("biz_zone_v2");
        customRename.setDictName("业务区域");

        BizException customEx = assertThrows(BizException.class, () -> dictService.saveDictType(customRename));
        assertTrue(customEx.getMessage().contains("创建后不允许修改"));
        verify(dictTypeMapper, never()).updateById(any(SysDictType.class));
    }

    @Test
    void shouldTranslateAuditActionUsingFullDictIncludingDisabledItemsAndFallback() {
        SysDictItem createItem = new SysDictItem();
        createItem.setItemValue("CREATE");
        createItem.setItemLabel("新增");
        createItem.setStatusFlag(1);

        SysDictItem legacyItem = new SysDictItem();
        legacyItem.setItemValue("LEGACY_OP");
        legacyItem.setItemLabel("历史操作");
        legacyItem.setStatusFlag(0);

        DictRuntimeVO runtime = new DictRuntimeVO("sys_audit_action", true, List.of(createItem, legacyItem));
        when(redisUtils.getString("tpcm:dict:v2:sys_audit_action")).thenReturn(JsonUtils.toJson(runtime));

        SysOperAudit row1 = new SysOperAudit();
        row1.setActionType("CREATE");
        row1.setResultStatus(1);
        row1.setOperTime(LocalDateTime.of(2026, 12, 16, 20, 0, 0));

        SysOperAudit row2 = new SysOperAudit();
        row2.setActionType("LEGACY_OP");
        row2.setResultStatus(1);
        row2.setOperTime(LocalDateTime.of(2026, 12, 16, 20, 0, 30));

        SysOperAudit row3 = new SysOperAudit();
        row3.setActionType("CUSTOM_ACT");
        row3.setResultStatus(0);
        row3.setOperTime(LocalDateTime.of(2026, 12, 16, 20, 1, 0));

        Page<SysOperAudit> page = new Page<>(1, 5000);
        page.setRecords(List.of(row1, row2, row3));
        when(operAuditMapper.selectPage(any(), any())).thenReturn(page);

        List<OperAuditExportVO> exported = auditService.listOperAuditsForExport(new OperAuditQueryDTO());
        assertEquals(3, exported.size());
        assertEquals("新增", exported.get(0).getActionType());
        assertEquals("历史操作", exported.get(1).getActionType());
        assertEquals("CUSTOM_ACT", exported.get(2).getActionType());
        assertEquals(Map.of("CREATE", "新增"), dictService.mapEnabledItemLabels("sys_audit_action"));
        assertEquals(Map.of("CREATE", "新增", "LEGACY_OP", "历史操作"), dictService.mapAllItemLabels("sys_audit_action"));
    }

    @Test
    void shouldSeparateSelectEnabledItemsAndHistoryTranslationWhenTypeDisabled() {
        SysDictType disabledType = new SysDictType();
        disabledType.setId(70200L);
        disabledType.setDictCode("biz_env");
        disabledType.setDictName("环境分类");
        disabledType.setStatusFlag(0);
        disabledType.setBuiltinFlag(0);

        SysDictItem prodItem = new SysDictItem();
        prodItem.setDictCode("biz_env");
        prodItem.setItemLabel("生产环境");
        prodItem.setItemValue("PROD");
        prodItem.setStatusFlag(1);

        SysDictItem oldItem = new SysDictItem();
        oldItem.setDictCode("biz_env");
        oldItem.setItemLabel("旧测试网");
        oldItem.setItemValue("OLD_TEST");
        oldItem.setStatusFlag(0);

        when(redisUtils.getString("tpcm:dict:v2:biz_env")).thenReturn(null);
        when(dictTypeMapper.selectOne(any())).thenReturn(disabledType);
        when(dictItemMapper.selectList(any())).thenReturn(List.of(prodItem, oldItem));

        DictRuntimeVO snapshot = dictService.getRuntimeDict("biz_env");
        assertFalse(snapshot.typeEnabled());
        assertEquals(2, snapshot.items().size());
        verify(redisUtils).set(eq("tpcm:dict:v2:biz_env"), anyString(), any());

        // 停用类型后：下拉启用列表返回空，但全量历史翻译仍可用
        when(redisUtils.getString("tpcm:dict:v2:biz_env")).thenReturn(JsonUtils.toJson(snapshot));
        assertTrue(dictService.listEnabledItemsByCode("biz_env").isEmpty());
        assertEquals(Map.of("PROD", "生产环境", "OLD_TEST", "旧测试网"), dictService.mapAllItemLabels("biz_env"));
    }

    @Test
    void shouldRejectAbsoluteTimeoutShorterThanIdleTimeout() {
        SecurityPolicyDTO dto = new SecurityPolicyDTO();
        dto.setPasswordCycleDays(90);
        dto.setPasswordWarnDays(7);
        dto.setPasswordMaxRetryCount(5);
        dto.setPasswordLockMinutes(15);
        dto.setTokenExpireMinutes(60);
        dto.setTokenAbsoluteExpireMinutes(30);
        dto.setTokenIdleRenewal(true);
        dto.setSiteName("可信管理平台");
        dto.setDefaultInitPassword("Trust@14723");

        BizException ex = assertThrows(BizException.class, () -> configService.updateSecurityPolicy(dto));
        assertTrue(ex.getMessage().contains("绝对最大在线时长"));
        verify(configMapper, never()).insert(any(SysConfig.class));
        verify(configMapper, never()).updateById(any(SysConfig.class));

        // 默认初始密码必须符合强口令规则（缺大写或中文冒充特殊字符均应拒绝）
        dto.setTokenAbsoluteExpireMinutes(720);
        dto.setDefaultInitPassword("trust@14723");
        BizException noUpperEx = assertThrows(BizException.class, () -> configService.updateSecurityPolicy(dto));
        assertTrue(noUpperEx.getMessage().contains("大写字母"));

        dto.setDefaultInitPassword("Trust14723中");
        BizException nonAsciiEx = assertThrows(BizException.class, () -> configService.updateSecurityPolicy(dto));
        assertTrue(nonAsciiEx.getMessage().contains("可见 ASCII"));
    }

    @Test
    void shouldValidateAndNormalizeDictItemTagStyleAndPreserveNullFieldsOnUpdate() {
        // 1. 非法标签颜色在参数校验阶段即拒绝，不触发数据库查询或写入
        DictItemSaveDTO badStyle = new DictItemSaveDTO();
        badStyle.setDictCode("biz_status");
        badStyle.setItemLabel("异常颜色");
        badStyle.setItemValue("ERR");
        badStyle.setTagStyle("purple");
        BizException badEx = assertThrows(BizException.class, () -> dictService.saveDictItem(badStyle));
        assertTrue(badEx.getMessage().contains("标签颜色样式非法"));
        verify(dictItemMapper, never()).insert(any(SysDictItem.class));

        // 2. 空白颜色默认回落为 primary，大写合法颜色归一化为小写
        assertEquals("primary", SysDictService.normalizeAndValidateTagStyle("   "));
        assertEquals("success", SysDictService.normalizeAndValidateTagStyle("  SUCCESS "));

        // 3. 更新字典项时保留未传入的 sortOrder / statusFlag，避免覆盖为 null
        SysDictItem existing = new SysDictItem();
        existing.setId(71100L);
        existing.setDictCode("biz_status");
        existing.setItemLabel("旧标签");
        existing.setItemValue("1");
        existing.setTagStyle("primary");
        existing.setSortOrder(5);
        existing.setStatusFlag(1);
        when(dictItemMapper.selectById(71100L)).thenReturn(existing);

        DictItemSaveDTO updateDto = new DictItemSaveDTO();
        updateDto.setId(71100L);
        updateDto.setDictCode("biz_status");
        updateDto.setItemLabel("已通过");
        updateDto.setItemValue("1");
        updateDto.setTagStyle("SUCCESS");
        updateDto.setSortOrder(null);
        updateDto.setStatusFlag(null);
        assertDoesNotThrow(() -> dictService.saveDictItem(updateDto));
        assertEquals("success", existing.getTagStyle());
        assertEquals(5, existing.getSortOrder());
        assertEquals(1, existing.getStatusFlag());
        verify(dictItemMapper).updateById(existing);
    }

    @Test
    void shouldEnforceRecordLevelBuiltinProtectionAcrossTypesAndItems() {
        // 1. 非 sys_* 的内置字典类型（builtinFlag=1）同样禁止删除、改码、停用，但允许改名与备注
        SysDictType bizBuiltinType = new SysDictType();
        bizBuiltinType.setId(70005L);
        bizBuiltinType.setDictCode("biz_action_switch");
        bizBuiltinType.setDictName("业务动作目录");
        bizBuiltinType.setStatusFlag(1);
        bizBuiltinType.setBuiltinFlag(1);
        when(dictTypeMapper.selectById(70005L)).thenReturn(bizBuiltinType);

        BizException delTypeEx = assertThrows(BizException.class, () -> dictService.deleteDictType(70005L));
        assertTrue(delTypeEx.getMessage().contains("系统内置字典"));

        DictTypeSaveDTO renameCodeDto = new DictTypeSaveDTO();
        renameCodeDto.setId(70005L);
        renameCodeDto.setDictCode("biz_action_renamed");
        renameCodeDto.setDictName("业务动作目录");
        renameCodeDto.setStatusFlag(1);
        BizException renameEx = assertThrows(BizException.class, () -> dictService.saveDictType(renameCodeDto));
        assertTrue(renameEx.getMessage().contains("创建后不允许修改"));

        DictTypeSaveDTO disableTypeDto = new DictTypeSaveDTO();
        disableTypeDto.setId(70005L);
        disableTypeDto.setDictCode("biz_action_switch");
        disableTypeDto.setDictName("业务动作目录");
        disableTypeDto.setStatusFlag(0);
        BizException disableTypeEx = assertThrows(BizException.class, () -> dictService.saveDictType(disableTypeDto));
        assertTrue(disableTypeEx.getMessage().contains("不允许停用"));

        DictTypeSaveDTO editLabelDto = new DictTypeSaveDTO();
        editLabelDto.setId(70005L);
        editLabelDto.setDictCode("biz_action_switch");
        editLabelDto.setDictName("业务动作目录（已更新名称）");
        editLabelDto.setStatusFlag(1);
        editLabelDto.setRemarkText("允许调整备注");
        assertDoesNotThrow(() -> dictService.saveDictType(editLabelDto));
        assertEquals("业务动作目录（已更新名称）", bizBuiltinType.getDictName());

        // 2. 人工新增字典类型与自定义字典项强制写入 builtinFlag = 0；内置字典禁止页面新增子项
        when(dictTypeMapper.selectOne(any())).thenReturn(null);
        DictTypeSaveDTO newType = new DictTypeSaveDTO();
        newType.setDictCode("custom_flag_test");
        newType.setDictName("测试自定义字典");
        dictService.saveDictType(newType);
        verify(dictTypeMapper).insert(argThat((SysDictType t) -> Integer.valueOf(0).equals(t.getBuiltinFlag())));

        // 2.1 内置字典（核心编码 sys_audit_action 或行级 builtinFlag=1）均禁止页面新增子项
        SysDictType coreType = new SysDictType();
        coreType.setId(70003L);
        coreType.setDictCode("sys_audit_action");
        coreType.setDictName("审计操作类型");
        coreType.setStatusFlag(1);
        coreType.setBuiltinFlag(1);
        when(dictTypeMapper.selectOne(any())).thenReturn(coreType);

        DictItemSaveDTO addUnderCore = new DictItemSaveDTO();
        addUnderCore.setDictCode("sys_audit_action");
        addUnderCore.setItemLabel("非法扩展动作");
        addUnderCore.setItemValue("BAD_EXT");
        addUnderCore.setTagStyle("info");
        BizException addCoreEx = assertThrows(BizException.class, () -> dictService.saveDictItem(addUnderCore));
        assertTrue(addCoreEx.getMessage().contains("不允许在页面新增数据项"));

        when(dictTypeMapper.selectOne(any())).thenReturn(bizBuiltinType);
        DictItemSaveDTO addUnderBizBuiltin = new DictItemSaveDTO();
        addUnderBizBuiltin.setDictCode("biz_action_switch");
        addUnderBizBuiltin.setItemLabel("非法扩展");
        addUnderBizBuiltin.setItemValue("BAD_BIZ");
        addUnderBizBuiltin.setTagStyle("info");
        assertThrows(BizException.class, () -> dictService.saveDictItem(addUnderBizBuiltin));

        // 2.2 自定义字典（即使处于停用状态）允许草稿新增子项，强制写 builtinFlag=0
        SysDictType customDisabledType = new SysDictType();
        customDisabledType.setId(70201L);
        customDisabledType.setDictCode("biz_custom_tag");
        customDisabledType.setDictName("业务标签");
        customDisabledType.setStatusFlag(0);
        customDisabledType.setBuiltinFlag(0);
        when(dictTypeMapper.selectOne(any())).thenReturn(customDisabledType);
        when(dictItemMapper.selectCount(any())).thenReturn(0L);
        DictItemSaveDTO newItem = new DictItemSaveDTO();
        newItem.setDictCode("biz_custom_tag");
        newItem.setItemLabel("核心区");
        newItem.setItemValue("CORE_ZONE");
        newItem.setTagStyle("info");
        dictService.saveDictItem(newItem);
        verify(dictItemMapper).insert(argThat((SysDictItem i) -> Integer.valueOf(0).equals(i.getBuiltinFlag())));

        // 3. 系统核心内置字典项（sys_exec_result, builtinFlag=1）：禁止删、禁止改键值、禁止停用，允许改标签/颜色/排序
        SysDictItem coreItem = new SysDictItem();
        coreItem.setId(71003L);
        coreItem.setDictCode("sys_exec_result");
        coreItem.setItemLabel("成功");
        coreItem.setItemValue("1");
        coreItem.setTagStyle("success");
        coreItem.setSortOrder(1);
        coreItem.setStatusFlag(1);
        coreItem.setBuiltinFlag(1);
        when(dictItemMapper.selectById(71003L)).thenReturn(coreItem);

        BizException delCoreEx = assertThrows(BizException.class, () -> dictService.deleteDictItem(71003L));
        assertTrue(delCoreEx.getMessage().contains("不允许删除"));
        verify(dictItemMapper, never()).deleteById(71003L);

        DictItemSaveDTO mutateVal = new DictItemSaveDTO();
        mutateVal.setId(71003L);
        mutateVal.setDictCode("sys_exec_result");
        mutateVal.setItemLabel("成功");
        mutateVal.setItemValue("2");
        mutateVal.setTagStyle("success");
        BizException mutateValEx = assertThrows(BizException.class, () -> dictService.saveDictItem(mutateVal));
        assertTrue(mutateValEx.getMessage().contains("创建后不允许修改"));

        DictItemSaveDTO disableCore = new DictItemSaveDTO();
        disableCore.setId(71003L);
        disableCore.setDictCode("sys_exec_result");
        disableCore.setItemLabel("成功");
        disableCore.setItemValue("1");
        disableCore.setTagStyle("success");
        disableCore.setStatusFlag(0);
        BizException disableCoreEx = assertThrows(BizException.class, () -> dictService.saveDictItem(disableCore));
        assertTrue(disableCoreEx.getMessage().contains("不允许停用"));

        DictItemSaveDTO editCoreVisual = new DictItemSaveDTO();
        editCoreVisual.setId(71003L);
        editCoreVisual.setDictCode("sys_exec_result");
        editCoreVisual.setItemLabel("执行成功");
        editCoreVisual.setItemValue("1");
        editCoreVisual.setTagStyle("primary");
        editCoreVisual.setSortOrder(2);
        editCoreVisual.setStatusFlag(1);
        assertDoesNotThrow(() -> dictService.saveDictItem(editCoreVisual));
        assertEquals("执行成功", coreItem.getItemLabel());

        // 4. 任意其他内置字典项（builtinFlag=1）：规则统一，同样禁止删/改键值/停用
        SysDictItem bizItem = new SysDictItem();
        bizItem.setId(71101L);
        bizItem.setDictCode("biz_action_switch");
        bizItem.setItemLabel("读");
        bizItem.setItemValue("read");
        bizItem.setTagStyle("primary");
        bizItem.setSortOrder(1);
        bizItem.setStatusFlag(1);
        bizItem.setBuiltinFlag(1);
        when(dictItemMapper.selectById(71101L)).thenReturn(bizItem);

        assertThrows(BizException.class, () -> dictService.deleteDictItem(71101L));
        DictItemSaveDTO disableBizItem = new DictItemSaveDTO();
        disableBizItem.setId(71101L);
        disableBizItem.setDictCode("biz_action_switch");
        disableBizItem.setItemLabel("读");
        disableBizItem.setItemValue("read");
        disableBizItem.setTagStyle("primary");
        disableBizItem.setStatusFlag(0);
        assertThrows(BizException.class, () -> dictService.saveDictItem(disableBizItem));

        // 5. 自定义字典项（builtinFlag=0）：锁定存储键值，允许改标签/颜色/停用/删除
        SysDictItem customItem = new SysDictItem();
        customItem.setId(79999L);
        customItem.setDictCode("biz_custom_tag");
        customItem.setItemLabel("临时扩展");
        customItem.setItemValue("TEMP_EXT");
        customItem.setTagStyle("info");
        customItem.setSortOrder(99);
        customItem.setStatusFlag(1);
        customItem.setBuiltinFlag(0);
        when(dictItemMapper.selectById(79999L)).thenReturn(customItem);

        DictItemSaveDTO mutateCustomVal = new DictItemSaveDTO();
        mutateCustomVal.setId(79999L);
        mutateCustomVal.setDictCode("biz_custom_tag");
        mutateCustomVal.setItemLabel("临时扩展V2");
        mutateCustomVal.setItemValue("TEMP_EXT_2");
        mutateCustomVal.setTagStyle("warning");
        mutateCustomVal.setStatusFlag(0);
        BizException mutateCustomEx = assertThrows(BizException.class, () -> dictService.saveDictItem(mutateCustomVal));
        assertTrue(mutateCustomEx.getMessage().contains("创建后不允许修改"));

        DictItemSaveDTO editCustom = new DictItemSaveDTO();
        editCustom.setId(79999L);
        editCustom.setDictCode("biz_custom_tag");
        editCustom.setItemLabel("临时扩展V2");
        editCustom.setItemValue("TEMP_EXT");
        editCustom.setTagStyle("warning");
        editCustom.setStatusFlag(0);
        assertDoesNotThrow(() -> dictService.saveDictItem(editCustom));
        assertEquals("临时扩展V2", customItem.getItemLabel());
        assertEquals(0, customItem.getStatusFlag());

        assertDoesNotThrow(() -> dictService.deleteDictItem(79999L));
        verify(dictItemMapper).deleteById(79999L);
    }
}
