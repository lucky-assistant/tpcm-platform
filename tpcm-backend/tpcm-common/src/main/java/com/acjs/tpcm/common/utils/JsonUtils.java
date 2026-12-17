package com.acjs.tpcm.common.utils;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.core.JacksonException;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JavaType;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.ext.javatime.deser.LocalDateDeserializer;
import tools.jackson.databind.ext.javatime.deser.LocalDateTimeDeserializer;
import tools.jackson.databind.ext.javatime.deser.LocalTimeDeserializer;
import tools.jackson.databind.ext.javatime.ser.LocalDateSerializer;
import tools.jackson.databind.ext.javatime.ser.LocalDateTimeSerializer;
import tools.jackson.databind.ext.javatime.ser.LocalTimeSerializer;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.module.SimpleModule;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.ser.std.ToStringSerializer;

import java.io.InputStream;
import java.math.BigInteger;
import java.text.SimpleDateFormat;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;

/**
 * 全场景通用 JSON 序列化与反序列化工具类（基于 Jackson 不可变线程安全 {@link JsonMapper} 封装）
 * <p>
 * 特性覆盖：
 * 1. 支持普通对象、嵌套复合对象、List、Set、Map 及任意多层复杂泛型嵌套（通过 {@link TypeReference}）；
 * 2. 原生内置 {@code java.time} 时间类型与传统 {@code java.util.Date} 统一格式化（支持 {@link #buildMapper(String, boolean)} 自定义时间格式）；
 * 3. 提供普通内部序列化与前端安全序列化（Long/BigInteger 转 String 防 JS 16位精度截断）双实例；
 * 4. 支持字节数组/输入流解析、内存级 Map/Bean 互转、JsonNode 树构造与点分路径安全提取、美化输出、合法性校验与深拷贝。
 * </p>
 */
public final class JsonUtils {

    private static final String DEFAULT_DATE_TIME_PATTERN = "yyyy-MM-dd HH:mm:ss";
    private static final String DEFAULT_DATE_PATTERN = "yyyy-MM-dd";
    private static final String DEFAULT_TIME_PATTERN = "HH:mm:ss";

    /**
     * 标准通用 JsonMapper（保留原始数值类型，适用于 Redis 缓存存储、内部组件序列化、跨服务传输）
     */
    private static final JsonMapper MAPPER = buildStandardMapper(false);

    /**
     * 前端交互安全 JsonMapper（将 Long / BigInteger 统一序列化为字符串，防止 19 位雪花 ID 在前端精度丢失）
     */
    private static final JsonMapper WEB_SAFE_MAPPER = buildStandardMapper(true);

    /**
     * 忽略 null 值输出的精简 JsonMapper
     */
    private static final JsonMapper NON_NULL_MAPPER = buildMapperBuilder(DEFAULT_DATE_TIME_PATTERN, false)
            .changeDefaultPropertyInclusion(incl -> incl
                    .withValueInclusion(JsonInclude.Include.NON_NULL)
                    .withContentInclusion(JsonInclude.Include.NON_NULL))
            .build();

    private JsonUtils() {
    }

    /**
     * 构建统一规范的不可变 JsonMapper 实例（使用默认 yyyy-MM-dd HH:mm:ss 时间格式）
     */
    public static JsonMapper buildStandardMapper(boolean longToString) {
        return buildMapper(DEFAULT_DATE_TIME_PATTERN, longToString);
    }

    /**
     * 构建支持自定义日期时间格式的专用 JsonMapper（推荐对接外部第三方接口时由 Client 静态复用）
     *
     * @param dateTimePattern 自定义 LocalDateTime / Date 格式模板（传空则回退 yyyy-MM-dd HH:mm:ss）
     * @param longToString    是否将 Long 与 BigInteger 序列化为字符串
     * @return 配置完毕的不可变线程安全 JsonMapper
     */
    public static JsonMapper buildMapper(String dateTimePattern, boolean longToString) {
        return buildMapperBuilder(dateTimePattern, longToString).build();
    }

    private static JsonMapper.Builder buildMapperBuilder(String dateTimePattern, boolean longToString) {
        String effectivePattern = (dateTimePattern == null || dateTimePattern.isBlank())
                ? DEFAULT_DATE_TIME_PATTERN
                : dateTimePattern.trim();
        TimeZone tz = TimeZone.getTimeZone("GMT+8");
        SimpleDateFormat legacyDateFmt = new SimpleDateFormat(effectivePattern);
        legacyDateFmt.setTimeZone(tz);

        SimpleModule timeModule = new SimpleModule("TpcmJavaTimeModule");
        DateTimeFormatter dtFormatter = DateTimeFormatter.ofPattern(effectivePattern);
        DateTimeFormatter dFormatter = DateTimeFormatter.ofPattern(DEFAULT_DATE_PATTERN);
        DateTimeFormatter tFormatter = DateTimeFormatter.ofPattern(DEFAULT_TIME_PATTERN);

        timeModule.addSerializer(LocalDateTime.class, new LocalDateTimeSerializer(dtFormatter));
        timeModule.addDeserializer(LocalDateTime.class, new LocalDateTimeDeserializer(dtFormatter));
        timeModule.addSerializer(LocalDate.class, new LocalDateSerializer(dFormatter));
        timeModule.addDeserializer(LocalDate.class, new LocalDateDeserializer(dFormatter));
        timeModule.addSerializer(LocalTime.class, new LocalTimeSerializer(tFormatter));
        timeModule.addDeserializer(LocalTime.class, new LocalTimeDeserializer(tFormatter));

        JsonMapper.Builder builder = JsonMapper.builder()
                .defaultTimeZone(tz)
                .defaultDateFormat(legacyDateFmt)
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .configure(SerializationFeature.FAIL_ON_EMPTY_BEANS, false)
                .configure(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS, false)
                .addModule(timeModule);

        if (longToString) {
            SimpleModule longModule = new SimpleModule("TpcmLongToStringModule");
            longModule.addSerializer(Long.class, ToStringSerializer.instance);
            longModule.addSerializer(Long.TYPE, ToStringSerializer.instance);
            longModule.addSerializer(BigInteger.class, ToStringSerializer.instance);
            builder.addModule(longModule);
        }
        return builder;
    }

    public static ObjectMapper getMapper() {
        return MAPPER;
    }

    public static ObjectMapper getWebSafeMapper() {
        return WEB_SAFE_MAPPER;
    }

    public static String toJson(Object obj) {
        if (obj == null) {
            return null;
        }
        try {
            return MAPPER.writeValueAsString(obj);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("JSON 序列化失败: " + e.getMessage(), e);
        }
    }

    public static String toJsonIgnoreNull(Object obj) {
        if (obj == null) {
            return null;
        }
        try {
            return NON_NULL_MAPPER.writeValueAsString(obj);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("JSON 忽略空值序列化失败: " + e.getMessage(), e);
        }
    }

    public static String toWebSafeJson(Object obj) {
        if (obj == null) {
            return null;
        }
        try {
            return WEB_SAFE_MAPPER.writeValueAsString(obj);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("Web安全 JSON 序列化失败: " + e.getMessage(), e);
        }
    }

    public static String toPrettyJson(Object obj) {
        if (obj == null) {
            return null;
        }
        try {
            return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(obj);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("JSON 格式化美化失败: " + e.getMessage(), e);
        }
    }

    public static <T> T parseObject(String json, Class<T> clazz) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readValue(json, clazz);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 反序列化为 " + clazz.getSimpleName() + " 失败: " + e.getMessage(), e);
        }
    }

    public static <T> T parseObject(String json, TypeReference<T> typeReference) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readValue(json, typeReference);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 复杂泛型反序列化失败: " + e.getMessage(), e);
        }
    }

    public static <T> List<T> parseList(String json, Class<T> elementClass) {
        if (json == null || json.isBlank()) {
            return Collections.emptyList();
        }
        try {
            JavaType listType = MAPPER.getTypeFactory().constructCollectionType(List.class, elementClass);
            return MAPPER.readValue(json, listType);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 反序列化为 List 失败: " + e.getMessage(), e);
        }
    }

    public static <T> Set<T> parseSet(String json, Class<T> elementClass) {
        if (json == null || json.isBlank()) {
            return Collections.emptySet();
        }
        try {
            JavaType setType = MAPPER.getTypeFactory().constructCollectionType(Set.class, elementClass);
            return MAPPER.readValue(json, setType);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 反序列化为 Set 失败: " + e.getMessage(), e);
        }
    }

    public static Map<String, Object> parseMap(String json) {
        return parseMap(json, String.class, Object.class);
    }

    public static <K, V> Map<K, V> parseMap(String json, Class<K> keyClass, Class<V> valueClass) {
        if (json == null || json.isBlank()) {
            return Collections.emptyMap();
        }
        try {
            JavaType mapType = MAPPER.getTypeFactory().constructMapType(LinkedHashMap.class, keyClass, valueClass);
            return MAPPER.readValue(json, mapType);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 反序列化为 Map 失败: " + e.getMessage(), e);
        }
    }

    public static JsonNode readTree(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return MAPPER.readTree(json);
        } catch (Exception e) {
            throw new IllegalArgumentException("解析 JsonNode 树失败: " + e.getMessage(), e);
        }
    }

    public static boolean isValidJson(String json) {
        if (json == null || json.isBlank()) {
            return false;
        }
        try {
            JsonNode node = MAPPER.readerFor(JsonNode.class)
                    .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                    .readTree(json);
            return node != null && (node.isObject() || node.isArray());
        } catch (Exception e) {
            return false;
        }
    }

    /**
     * 美化已有的 JSON 字符串（带标准缩进与换行，适合日志排查与界面展示）
     */
    public static String formatJson(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return rawJson;
        }
        try {
            JsonNode tree = MAPPER.readTree(rawJson);
            return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(tree);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 字符串美化失败: " + e.getMessage(), e);
        }
    }

    /**
     * 压缩已有的 JSON 字符串（去除多余空格与换行，减少日志或存储体积）
     */
    public static String compressJson(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) {
            return rawJson;
        }
        try {
            JsonNode tree = MAPPER.readTree(rawJson);
            return MAPPER.writeValueAsString(tree);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 字符串压缩失败: " + e.getMessage(), e);
        }
    }

    public static <T> T deepCopy(T source, Class<T> clazz) {
        if (source == null) {
            return null;
        }
        return parseObject(toJson(source), clazz);
    }

    public static byte[] toJsonBytes(Object obj) {
        if (obj == null) {
            return new byte[0];
        }
        try {
            return MAPPER.writeValueAsBytes(obj);
        } catch (JacksonException e) {
            throw new IllegalArgumentException("JSON 字节序列化失败: " + e.getMessage(), e);
        }
    }

    public static <T> T parseObject(byte[] bytes, Class<T> clazz) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        try {
            return MAPPER.readValue(bytes, clazz);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 字节反序列化为 " + clazz.getSimpleName() + " 失败: " + e.getMessage(), e);
        }
    }

    public static <T> T parseObject(InputStream inputStream, Class<T> clazz) {
        if (inputStream == null) {
            return null;
        }
        try {
            return MAPPER.readValue(inputStream, clazz);
        } catch (Exception e) {
            throw new IllegalArgumentException("JSON 流反序列化为 " + clazz.getSimpleName() + " 失败: " + e.getMessage(), e);
        }
    }

    public static <T> T convertValue(Object fromValue, Class<T> toValueType) {
        if (fromValue == null) {
            return null;
        }
        return MAPPER.convertValue(fromValue, toValueType);
    }

    public static <T> T convertValue(Object fromValue, TypeReference<T> typeReference) {
        if (fromValue == null) {
            return null;
        }
        return MAPPER.convertValue(fromValue, typeReference);
    }

    public static Map<String, Object> toMap(Object obj) {
        if (obj == null) {
            return Collections.emptyMap();
        }
        return MAPPER.convertValue(obj, new TypeReference<LinkedHashMap<String, Object>>() {});
    }

    public static <T> T fromMap(Map<?, ?> map, Class<T> clazz) {
        if (map == null || map.isEmpty()) {
            return null;
        }
        return MAPPER.convertValue(map, clazz);
    }

    public static ObjectNode createObjectNode() {
        return MAPPER.createObjectNode();
    }

    public static ArrayNode createArrayNode() {
        return MAPPER.createArrayNode();
    }

    public static String getString(JsonNode root, String dotPath) {
        JsonNode node = navigatePath(root, dotPath);
        if (node == null || node.isNull() || node.isMissingNode() || !node.isValueNode()) {
            return null;
        }
        return node.asString(null);
    }

    public static Long getLong(JsonNode root, String dotPath) {
        JsonNode node = navigatePath(root, dotPath);
        if (node == null || node.isNull() || node.isMissingNode() || !node.isValueNode()) {
            return null;
        }
        if (node.isNumber()) {
            return node.asLongOpt().stream().boxed().findFirst().orElse(null);
        }
        String text = node.asString(null);
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static Integer getInt(JsonNode root, String dotPath) {
        JsonNode node = navigatePath(root, dotPath);
        if (node == null || node.isNull() || node.isMissingNode() || !node.isValueNode()) {
            return null;
        }
        if (node.isNumber()) {
            return node.asIntOpt().stream().boxed().findFirst().orElse(null);
        }
        String text = node.asString(null);
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static JsonNode navigatePath(JsonNode root, String dotPath) {
        if (root == null || dotPath == null || dotPath.isBlank()) {
            return null;
        }
        JsonNode current = root;
        for (String segment : dotPath.split("\\.")) {
            if (current == null || current.isNull() || current.isMissingNode()) {
                return null;
            }
            current = current.get(segment);
        }
        return current;
    }

    public static void main(String[] args) {
        System.out.println("=== Jackson 序列化与前端 Long 防精度丢失演示 ===");
        Map<String, Object> sampleUser = new LinkedHashMap<>();
        sampleUser.put("id", 1862519283746519041L);
        sampleUser.put("userAccount", "admin");
        sampleUser.put("loginTime", LocalDateTime.of(2026, 11, 29, 20, 30, 0));
        sampleUser.put("nullField", null);

        String standardJson = toJson(sampleUser);
        System.out.println("标准JSON: " + standardJson);
        System.out.println("忽略空值JSON: " + toJsonIgnoreNull(sampleUser));
        System.out.println("前端安全JSON(Long转String): " + toWebSafeJson(sampleUser));
        String pretty = formatJson(standardJson);
        System.out.println("美化JSON:\n" + pretty);
        System.out.println("压缩JSON: " + compressJson(pretty));
    }
}
