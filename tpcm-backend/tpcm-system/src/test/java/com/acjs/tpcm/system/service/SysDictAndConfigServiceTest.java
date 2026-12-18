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
        verify(redisUtils).delete("tpcm:dict:biz_order_type");
    }

    @Test
    void shouldBlockRenamingBuiltinDictCode() {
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
        assertTrue(ex.getMessage().contains("系统内置字典编码"));
        verify(dictTypeMapper, never()).updateById(any(SysDictType.class));
    }

    @Test
    void shouldTranslateAuditActionUsingRedisDictOnExportWithFallback() {
        SysDictItem createItem = new SysDictItem();
        createItem.setItemValue("CREATE");
        createItem.setItemLabel("新增");
        when(redisUtils.getString("tpcm:dict:sys_audit_action")).thenReturn(JsonUtils.toJson(List.of(createItem)));

        SysOperAudit row1 = new SysOperAudit();
        row1.setActionType("CREATE");
        row1.setResultStatus(1);
        row1.setOperTime(LocalDateTime.of(2026, 12, 16, 20, 0, 0));

        SysOperAudit row2 = new SysOperAudit();
        row2.setActionType("CUSTOM_ACT");
        row2.setResultStatus(0);
        row2.setOperTime(LocalDateTime.of(2026, 12, 16, 20, 1, 0));

        Page<SysOperAudit> page = new Page<>(1, 5000);
        page.setRecords(List.of(row1, row2));
        when(operAuditMapper.selectPage(any(), any())).thenReturn(page);

        List<OperAuditExportVO> exported = auditService.listOperAuditsForExport(new OperAuditQueryDTO());
        assertEquals(2, exported.size());
        assertEquals("新增", exported.get(0).getActionType());
        assertEquals("CUSTOM_ACT", exported.get(1).getActionType());
        assertEquals(Map.of("CREATE", "新增"), dictService.mapEnabledItemLabels("sys_audit_action"));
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
        when(dictItemMapper.selectCount(any())).thenReturn(0L);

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
}
