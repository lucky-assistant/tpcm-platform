package com.acjs.tpcm.system.controller;

import com.acjs.tpcm.common.utils.IdUtils;
import com.acjs.tpcm.common.utils.JsonUtils;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.web.handler.GlobalExceptionHandler;
import com.acjs.tpcm.system.domain.entity.SysDictItem;
import com.acjs.tpcm.system.domain.entity.SysDictType;
import com.acjs.tpcm.system.mapper.SysDictItemMapper;
import com.acjs.tpcm.system.mapper.SysDictTypeMapper;
import com.acjs.tpcm.system.service.SysDictService;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.io.Serializable;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/**
 * 数据字典全链路 HTTP 端到端测试（MockMvc -> Controller -> Service -> 有状态内存 Mapper/Redis -> GlobalExceptionHandler）。
 */
class SysDictControllerE2ETest {

    private static final Pattern CONDITION_PATTERN = Pattern.compile(
            "\\(?\\s*([a-zA-Z0-9_]+)\\s*(=|<>|!=|LIKE)\\s*#\\{ew\\.paramNameValuePairs\\.([a-zA-Z0-9_]+)\\}\\s*\\)?",
            Pattern.CASE_INSENSITIVE
    );

    private Map<Long, SysDictType> typeStore;
    private Map<Long, SysDictItem> itemStore;
    private Map<String, String> redisStore;
    private MockMvc mockMvc;

    @BeforeAll
    static void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysDictType.class);
        TableInfoHelper.initTableInfo(assistant, SysDictItem.class);
    }

    @BeforeEach
    void setUp() {
        typeStore = new ConcurrentHashMap<>();
        itemStore = new ConcurrentHashMap<>();
        redisStore = new ConcurrentHashMap<>();

        // 预置内置字典 sys_common_status 与两个内置项
        SysDictType commonType = new SysDictType();
        commonType.setId(70001L);
        commonType.setDictCode("sys_common_status");
        commonType.setDictName("通用启停状态");
        commonType.setStatusFlag(1);
        commonType.setBuiltinFlag(1);
        commonType.setDeletedId(0L);
        typeStore.put(commonType.getId(), commonType);

        SysDictItem onItem = new SysDictItem();
        onItem.setId(71001L);
        onItem.setDictCode("sys_common_status");
        onItem.setItemLabel("正常启用");
        onItem.setItemValue("1");
        onItem.setTagStyle("success");
        onItem.setSortOrder(1);
        onItem.setStatusFlag(1);
        onItem.setBuiltinFlag(1);
        itemStore.put(onItem.getId(), onItem);

        SysDictItem offItem = new SysDictItem();
        offItem.setId(71002L);
        offItem.setDictCode("sys_common_status");
        offItem.setItemLabel("已停用");
        offItem.setItemValue("0");
        offItem.setTagStyle("danger");
        offItem.setSortOrder(2);
        offItem.setStatusFlag(1);
        offItem.setBuiltinFlag(1);
        itemStore.put(offItem.getId(), offItem);

        SysDictTypeMapper typeMapper = createTypeMapperProxy();
        SysDictItemMapper itemMapper = createItemMapperProxy();

        RedisUtils redisUtils = mock(RedisUtils.class);
        when(redisUtils.getString(anyString())).thenAnswer(inv -> redisStore.get(inv.getArgument(0, String.class)));
        doAnswer(inv -> {
            String key = inv.getArgument(0, String.class);
            Object val = inv.getArgument(1);
            redisStore.put(key, val instanceof String s ? s : JsonUtils.toJson(val));
            return null;
        }).when(redisUtils).set(anyString(), any(), any(Duration.class));
        doAnswer(inv -> {
            String key = inv.getArgument(0, String.class);
            redisStore.remove(key);
            return null;
        }).when(redisUtils).delete(anyString());
        doAnswer(inv -> {
            String prefix = inv.getArgument(0, String.class);
            redisStore.keySet().removeIf(k -> k.startsWith(prefix));
            return 0L;
        }).when(redisUtils).deleteByPrefix(anyString());

        SysDictService dictService = new SysDictService(typeMapper, itemMapper, redisUtils);
        mockMvc = MockMvcBuilders.standaloneSetup(
                        new SysDictController(dictService),
                        new OpenGatewayController(dictService, null, null, null))
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();
    }

    @Test
    void builtinDictEnforcesReadonlyKeysAndAllowsLabelStyleUpdateWithCacheEviction() throws Exception {
        // 1. 禁止在系统内置字典下新增子项
        mockMvc.perform(post("/system/dicts/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"dictCode":"sys_common_status","itemLabel":"草稿","itemValue":"2","tagStyle":"info","sortOrder":3,"statusFlag":1}
                                """))
                .andExpect(jsonPath("$.code").value(not(200)))
                .andExpect(jsonPath("$.message").value(containsString("不允许在页面新增数据项")));

        // 2. 禁止修改内置字典编码与停用内置字典
        mockMvc.perform(put("/system/dicts/types")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"id":70001,"dictCode":"sys_status_v2","dictName":"通用启停状态","statusFlag":1}
                                """))
                .andExpect(jsonPath("$.code").value(not(200)))
                .andExpect(jsonPath("$.message").value(containsString("创建后不允许修改")));

        mockMvc.perform(put("/system/dicts/types")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"id":70001,"dictCode":"sys_common_status","dictName":"通用启停状态","statusFlag":0}
                                """))
                .andExpect(jsonPath("$.code").value(not(200)))
                .andExpect(jsonPath("$.message").value(containsString("不允许停用")));

        // 3. 预热缓存后更新内置项标签和颜色，验证缓存失效并立即生效
        mockMvc.perform(get("/system/dicts/runtime/sys_common_status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.items[0].itemLabel").value("正常启用"));

        mockMvc.perform(put("/system/dicts/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"id":71001,"dictCode":"sys_common_status","itemLabel":"启用中","itemValue":"1","tagStyle":"primary","sortOrder":1,"statusFlag":1}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/system/dicts/runtime/sys_common_status"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.typeEnabled").value(true))
                .andExpect(jsonPath("$.data.items[0].itemLabel").value("启用中"))
                .andExpect(jsonPath("$.data.items[0].tagStyle").value("primary"));
    }

    @Test
    void customDictFullLifecycleSeparatesSelectAndHistoryAndLocksImmutableFields() throws Exception {
        // 1. 创建停用态自定义字典 biz_zone
        mockMvc.perform(post("/system/dicts/types")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"dictCode":"BIZ_ZONE","dictName":"业务区域","statusFlag":0,"remarkText":"草稿态维护"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));

        SysDictType createdType = typeStore.values().stream()
                .filter(t -> "biz_zone".equals(t.getDictCode()))
                .findFirst()
                .orElseThrow();
        assertEquals(0, createdType.getBuiltinFlag());

        // 2. 停用态下草稿新增两个子项：CORE（启用）、OLD（停用）
        mockMvc.perform(post("/system/dicts/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"dictCode":"biz_zone","itemLabel":"核心区","itemValue":"CORE","tagStyle":"success","sortOrder":1,"statusFlag":1}
                                """))
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(post("/system/dicts/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"dictCode":"biz_zone","itemLabel":"老机房","itemValue":"OLD","tagStyle":"warning","sortOrder":2,"statusFlag":0}
                                """))
                .andExpect(jsonPath("$.code").value(200));

        SysDictItem coreItem = itemStore.values().stream()
                .filter(i -> "CORE".equals(i.getItemValue()))
                .findFirst()
                .orElseThrow();
        SysDictItem oldItem = itemStore.values().stream()
                .filter(i -> "OLD".equals(i.getItemValue()))
                .findFirst()
                .orElseThrow();

        // 3. 类型停用期间：runtime 返回 typeEnabled=false 且含全量 2 项；data 与 OpenAPI 均返回空
        mockMvc.perform(get("/system/dicts/runtime/biz_zone"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.typeEnabled").value(false))
                .andExpect(jsonPath("$.data.items", hasSize(2)));

        mockMvc.perform(get("/system/dicts/data/biz_zone"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));

        mockMvc.perform(get("/open/gateway/dicts/biz_zone"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));

        // 4. 不可变契约校验：自定义字典禁止改 dictCode，自定义子项禁止改 itemValue
        mockMvc.perform(put("/system/dicts/types")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + createdType.getId()
                                + ",\"dictCode\":\"biz_zone_new\",\"dictName\":\"业务区域\",\"statusFlag\":0}"))
                .andExpect(jsonPath("$.code").value(not(200)))
                .andExpect(jsonPath("$.message").value(containsString("创建后不允许修改")));

        mockMvc.perform(put("/system/dicts/items")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + coreItem.getId()
                                + ",\"dictCode\":\"biz_zone\",\"itemLabel\":\"核心区\",\"itemValue\":\"CORE_2\",\"tagStyle\":\"success\",\"sortOrder\":1,\"statusFlag\":1}"))
                .andExpect(jsonPath("$.code").value(not(200)))
                .andExpect(jsonPath("$.message").value(containsString("创建后不允许修改")));

        // 5. 启用 biz_zone 后：runtime 返回 typeEnabled=true + 全量 2 项；data 与 OpenAPI 仅返回启用项 CORE
        mockMvc.perform(put("/system/dicts/types")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":" + createdType.getId()
                                + ",\"dictCode\":\"biz_zone\",\"dictName\":\"业务区域\",\"statusFlag\":1}"))
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/system/dicts/runtime/biz_zone"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.typeEnabled").value(true))
                .andExpect(jsonPath("$.data.items", hasSize(2)));

        mockMvc.perform(get("/system/dicts/data/biz_zone"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].itemValue").value("CORE"));

        mockMvc.perform(get("/open/gateway/dicts/biz_zone"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].itemValue").value("CORE"));

        // 6. 存在子项时禁删类型；清空子项后方可删类型，删后 runtime 归空
        mockMvc.perform(delete("/system/dicts/types/{id}", createdType.getId()))
                .andExpect(jsonPath("$.code").value(not(200)))
                .andExpect(jsonPath("$.message").value(containsString("请先删除数据项")));

        mockMvc.perform(delete("/system/dicts/items/{id}", coreItem.getId()))
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(delete("/system/dicts/items/{id}", oldItem.getId()))
                .andExpect(jsonPath("$.code").value(200));
        mockMvc.perform(delete("/system/dicts/types/{id}", createdType.getId()))
                .andExpect(jsonPath("$.code").value(200));

        mockMvc.perform(get("/system/dicts/runtime/biz_zone"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.typeEnabled").value(false))
                .andExpect(jsonPath("$.data.items", hasSize(0)));
    }

    private SysDictTypeMapper createTypeMapperProxy() {
        return (SysDictTypeMapper) Proxy.newProxyInstance(
                SysDictTypeMapper.class.getClassLoader(),
                new Class<?>[]{SysDictTypeMapper.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "insert" -> {
                            SysDictType t = (SysDictType) args[0];
                            if (t.getId() == null) t.setId(IdUtils.nextSnowflakeId());
                            if (t.getDeletedId() == null) t.setDeletedId(0L);
                            typeStore.put(t.getId(), t);
                            return 1;
                        }
                        case "updateById" -> {
                            SysDictType t = (SysDictType) args[0];
                            typeStore.put(t.getId(), t);
                            return 1;
                        }
                        case "deleteById" -> {
                            Object id = args[0] instanceof SysDictType t ? t.getId() : args[0];
                            SysDictType removed = typeStore.remove(id);
                            return removed == null ? 0 : 1;
                        }
                        case "selectById" -> {
                            return typeStore.get((Serializable) args[0]);
                        }
                        case "selectOne" -> {
                            AbstractWrapper<?, ?, ?> w = (AbstractWrapper<?, ?, ?>) args[0];
                            return typeStore.values().stream()
                                    .filter(t -> matchesType(t, w))
                                    .findFirst()
                                    .orElse(null);
                        }
                        case "selectList" -> {
                            AbstractWrapper<?, ?, ?> w = (AbstractWrapper<?, ?, ?>) args[0];
                            return typeStore.values().stream()
                                    .filter(t -> matchesType(t, w))
                                    .sorted(Comparator.comparing(SysDictType::getId))
                                    .toList();
                        }
                        case "selectCount" -> {
                            AbstractWrapper<?, ?, ?> w = (AbstractWrapper<?, ?, ?>) args[0];
                            return typeStore.values().stream().filter(t -> matchesType(t, w)).count();
                        }
                        case "toString" -> {
                            return "InMemorySysDictTypeMapper";
                        }
                        default -> throw new UnsupportedOperationException("Unmocked type mapper method: " + method.getName());
                    }
                });
    }

    private SysDictItemMapper createItemMapperProxy() {
        return (SysDictItemMapper) Proxy.newProxyInstance(
                SysDictItemMapper.class.getClassLoader(),
                new Class<?>[]{SysDictItemMapper.class},
                (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "insert" -> {
                            SysDictItem item = (SysDictItem) args[0];
                            if (item.getId() == null) item.setId(IdUtils.nextSnowflakeId());
                            itemStore.put(item.getId(), item);
                            return 1;
                        }
                        case "updateById" -> {
                            SysDictItem item = (SysDictItem) args[0];
                            itemStore.put(item.getId(), item);
                            return 1;
                        }
                        case "deleteById" -> {
                            Object id = args[0] instanceof SysDictItem i ? i.getId() : args[0];
                            SysDictItem removed = itemStore.remove(id);
                            return removed == null ? 0 : 1;
                        }
                        case "selectById" -> {
                            return itemStore.get((Serializable) args[0]);
                        }
                        case "selectList" -> {
                            AbstractWrapper<?, ?, ?> w = (AbstractWrapper<?, ?, ?>) args[0];
                            return itemStore.values().stream()
                                    .filter(i -> matchesItem(i, w))
                                    .sorted(Comparator.comparing((SysDictItem i) -> i.getSortOrder() == null ? 0 : i.getSortOrder())
                                            .thenComparing(SysDictItem::getId))
                                    .toList();
                        }
                        case "selectCount" -> {
                            AbstractWrapper<?, ?, ?> w = (AbstractWrapper<?, ?, ?>) args[0];
                            return itemStore.values().stream().filter(i -> matchesItem(i, w)).count();
                        }
                        case "toString" -> {
                            return "InMemorySysDictItemMapper";
                        }
                        default -> throw new UnsupportedOperationException("Unmocked item mapper method: " + method.getName());
                    }
                });
    }

    private static boolean matchesType(SysDictType t, AbstractWrapper<?, ?, ?> w) {
        if (w == null) return true;
        return matchConditions(w.getSqlSegment(), w.getParamNameValuePairs(), col -> switch (col) {
            case "id" -> t.getId();
            case "dict_code" -> t.getDictCode();
            case "dict_name" -> t.getDictName();
            case "status_flag" -> t.getStatusFlag();
            case "deleted_id" -> t.getDeletedId();
            default -> null;
        });
    }

    private static boolean matchesItem(SysDictItem i, AbstractWrapper<?, ?, ?> w) {
        if (w == null) return true;
        return matchConditions(w.getSqlSegment(), w.getParamNameValuePairs(), col -> switch (col) {
            case "id" -> i.getId();
            case "dict_code" -> i.getDictCode();
            case "item_value" -> i.getItemValue();
            case "status_flag" -> i.getStatusFlag();
            default -> null;
        });
    }

    private static boolean matchConditions(String sql, Map<String, Object> pairs, java.util.function.Function<String, Object> getter) {
        if (sql == null || sql.isBlank()) {
            return true;
        }
        Matcher m = CONDITION_PATTERN.matcher(sql);
        while (m.find()) {
            String col = m.group(1).toLowerCase(Locale.ROOT);
            String op = m.group(2).toUpperCase(Locale.ROOT);
            Object actual = getter.apply(col);
            Object expected = pairs.get(m.group(3));
            if ("=".equals(op)) {
                if (!Objects.equals(actual == null ? null : String.valueOf(actual),
                        expected == null ? null : String.valueOf(expected))) {
                    return false;
                }
            } else if ("<>".equals(op) || "!=".equals(op)) {
                if (Objects.equals(actual == null ? null : String.valueOf(actual),
                        expected == null ? null : String.valueOf(expected))) {
                    return false;
                }
            }
        }
        return true;
    }
}
