package com.acjs.tpcm.common.utils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;

/**
 * 通用集合与批处理工具类（纯 JDK 实现，零框架耦合）
 * <p>
 * 聚焦真实业务高频痛点：
 * 1. 空安全判断与空集合兜底；
 * 2. 列表分批切片 {@link #partition}（常用于数据库批量写入、SQL {@code IN (...)} 超过 1000 条拆批查询）；
 * 3. 安全转 Map {@link #toMap}（默认遇重复 Key 保留后者，避免原生 {@code Collectors.toMap} 抛 IllegalStateException 崩溃）；
 * 4. 按属性保序去重 {@link #distinctBy}、分组 {@link #groupBy}、集合交/并/差运算与首尾安全取值。
 * </p>
 */
public final class CollectionUtils {

    private CollectionUtils() {
    }

    public static boolean isEmpty(Collection<?> collection) {
        return collection == null || collection.isEmpty();
    }

    public static boolean isNotEmpty(Collection<?> collection) {
        return !isEmpty(collection);
    }

    public static boolean isEmpty(Map<?, ?> map) {
        return map == null || map.isEmpty();
    }

    public static boolean isNotEmpty(Map<?, ?> map) {
        return !isEmpty(map);
    }

    public static <T> List<T> emptyIfNull(List<T> list) {
        return list == null ? Collections.emptyList() : list;
    }

    public static <T> Set<T> emptyIfNull(Set<T> set) {
        return set == null ? Collections.emptySet() : set;
    }

    public static <K, V> Map<K, V> emptyIfNull(Map<K, V> map) {
        return map == null ? Collections.emptyMap() : map;
    }

    /**
     * 将大列表按固定批次大小切分为多个独立子列表（每个子列表为独立副本，避免 subList 视图引发并发修改异常）
     *
     * @param list      原始列表
     * @param batchSize 每批最大元素数量（必须大于 0）
     * @return 分批后的二维列表
     */
    public static <T> List<List<T>> partition(List<T> list, int batchSize) {
        if (batchSize <= 0) {
            throw new IllegalArgumentException("分批大小 batchSize 必须大于 0");
        }
        if (isEmpty(list)) {
            return Collections.emptyList();
        }
        int total = list.size();
        // 使用无溢出写法，避免 batchSize 较大（如 Integer.MAX_VALUE）时 total + batchSize 溢出为负数
        int batchCount = (total - 1) / batchSize + 1;
        List<List<T>> result = new ArrayList<>(batchCount);
        for (int i = 0; i < total; ) {
            int end = (total - i > batchSize) ? (i + batchSize) : total;
            result.add(new ArrayList<>(list.subList(i, end)));
            i = end;
        }
        return result;
    }

    /**
     * 将集合安全转换为保持顺序的 Map（key 重复时后者覆盖前者，跳过 null 元素与 null 键）
     */
    public static <T, K> Map<K, T> toMap(Collection<T> collection, Function<T, K> keyMapper) {
        return toMap(collection, keyMapper, Function.identity());
    }

    /**
     * 将集合安全转换为保持顺序的 Map（支持自定义键值映射，key 重复时后者覆盖前者，不抛重复键异常）
     */
    public static <T, K, V> Map<K, V> toMap(
            Collection<T> collection, Function<T, K> keyMapper, Function<T, V> valueMapper) {
        Objects.requireNonNull(keyMapper, "keyMapper 不能为空");
        Objects.requireNonNull(valueMapper, "valueMapper 不能为空");
        if (isEmpty(collection)) {
            return Collections.emptyMap();
        }
        Map<K, V> map = new LinkedHashMap<>(collection.size());
        for (T item : collection) {
            if (item == null) {
                continue;
            }
            K key = keyMapper.apply(item);
            if (key != null) {
                map.put(key, valueMapper.apply(item));
            }
        }
        return map;
    }

    /**
     * 按提取键对集合保序分组（自动跳过 null 元素与 null 分组键）
     */
    public static <T, K> Map<K, List<T>> groupBy(Collection<T> collection, Function<T, K> keyMapper) {
        Objects.requireNonNull(keyMapper, "keyMapper 不能为空");
        if (isEmpty(collection)) {
            return Collections.emptyMap();
        }
        Map<K, List<T>> grouped = new LinkedHashMap<>();
        for (T item : collection) {
            if (item == null) {
                continue;
            }
            K key = keyMapper.apply(item);
            if (key != null) {
                grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(item);
            }
        }
        return grouped;
    }

    /**
     * 按指定字段提取键保序去重（保留首次出现的元素）
     */
    public static <T, K> List<T> distinctBy(Collection<T> collection, Function<T, K> keyExtractor) {
        Objects.requireNonNull(keyExtractor, "keyExtractor 不能为空");
        if (isEmpty(collection)) {
            return Collections.emptyList();
        }
        Set<K> seen = new LinkedHashSet<>(collection.size());
        List<T> result = new ArrayList<>(collection.size());
        for (T item : collection) {
            if (item != null && seen.add(keyExtractor.apply(item))) {
                result.add(item);
            }
        }
        return result;
    }

    /**
     * 计算两个集合的交集（保持第一个集合顺序并去重）
     */
    public static <T> List<T> intersection(Collection<T> first, Collection<T> second) {
        if (isEmpty(first) || isEmpty(second)) {
            return Collections.emptyList();
        }
        Set<T> secondSet = new LinkedHashSet<>(second);
        Set<T> result = new LinkedHashSet<>();
        for (T item : first) {
            if (secondSet.contains(item)) {
                result.add(item);
            }
        }
        return new ArrayList<>(result);
    }

    /**
     * 计算两个集合的并集（保序去重）
     */
    public static <T> List<T> union(Collection<T> first, Collection<T> second) {
        Set<T> result = new LinkedHashSet<>();
        if (isNotEmpty(first)) {
            result.addAll(first);
        }
        if (isNotEmpty(second)) {
            result.addAll(second);
        }
        return new ArrayList<>(result);
    }

    /**
     * 计算集合差集（存在于 first 但不存在于 second 的元素，保序去重）
     */
    public static <T> List<T> difference(Collection<T> first, Collection<T> second) {
        if (isEmpty(first)) {
            return Collections.emptyList();
        }
        Set<T> result = new LinkedHashSet<>(first);
        if (isNotEmpty(second)) {
            result.removeAll(second);
        }
        return new ArrayList<>(result);
    }

    /**
     * 安全获取列表首元素（空列表返回 null）
     */
    public static <T> T firstOrNull(List<T> list) {
        return isEmpty(list) ? null : list.get(0);
    }

    /**
     * 安全获取列表末元素（空列表返回 null）
     */
    public static <T> T lastOrNull(List<T> list) {
        return isEmpty(list) ? null : list.get(list.size() - 1);
    }

    /**
     * 完整用法演示示例（可直接运行）
     */
    public static void main(String[] args) {
        List<Integer> ids = List.of(1, 2, 3, 4, 5, 6, 7);
        System.out.println("=== 1. 分批切片 partition(batchSize=3) ===");
        System.out.println(partition(ids, 3));

        System.out.println("\n=== 2. 集合交并差运算 ===");
        List<String> a = List.of("sys:user:view", "sys:user:create", "sys:role:view");
        List<String> b = List.of("sys:role:view", "sys:dept:view");
        System.out.println("交集: " + intersection(a, b));
        System.out.println("并集: " + union(a, b));
        System.out.println("差集(a-b): " + difference(a, b));

        System.out.println("\n=== 3. 按属性保序去重与安全 toMap ===");
        record UserItem(Long id, String name) {}
        List<UserItem> items = List.of(new UserItem(1L, "张三"), new UserItem(2L, "李四"), new UserItem(1L, "张三(新)"));
        System.out.println("distinctBy id : " + distinctBy(items, UserItem::id));
        System.out.println("安全 toMap    : " + toMap(items, UserItem::id, UserItem::name));
    }
}
