package com.acjs.tpcm.common.utils;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link CollectionUtils} 单元测试
 */
class CollectionUtilsTest {

    record Item(Long id, String group, String name) {}

    @Test
    void shouldPartitionAndOperateSets() {
        assertEquals(List.of(List.of(1, 2, 3), List.of(4, 5, 6), List.of(7)),
                CollectionUtils.partition(List.of(1, 2, 3, 4, 5, 6, 7), 3));
        assertEquals(List.of(List.of(1, 2, 3)),
                CollectionUtils.partition(List.of(1, 2, 3), Integer.MAX_VALUE));
        assertTrue(CollectionUtils.partition(null, 3).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> CollectionUtils.partition(List.of(1), 0));

        assertEquals(List.of("b"), CollectionUtils.intersection(List.of("a", "b"), List.of("b", "c")));
        assertEquals(List.of("a", "b", "c"), CollectionUtils.union(List.of("a", "b"), List.of("b", "c")));
        assertEquals(List.of("a"), CollectionUtils.difference(List.of("a", "b"), List.of("b", "c")));
        assertEquals("a", CollectionUtils.firstOrNull(List.of("a", "b")));
        assertEquals("b", CollectionUtils.lastOrNull(List.of("a", "b")));
        assertNull(CollectionUtils.firstOrNull(List.of()));
    }

    @Test
    void shouldConvertToMapGroupAndDistinctSafely() {
        List<Item> list = List.of(
                new Item(1L, "g1", "A"),
                new Item(2L, "g1", "B"),
                new Item(1L, "g2", "A_NEW"));

        // 遇重复 key 保留后者不抛异常
        Map<Long, String> map = CollectionUtils.toMap(list, Item::id, Item::name);
        assertEquals(2, map.size());
        assertEquals("A_NEW", map.get(1L));

        Map<String, List<Item>> grouped = CollectionUtils.groupBy(list, Item::group);
        assertEquals(2, grouped.get("g1").size());
        assertEquals(1, grouped.get("g2").size());

        List<Item> distinct = CollectionUtils.distinctBy(list, Item::id);
        assertEquals(2, distinct.size());
        assertEquals("A", distinct.get(0).name());
    }
}
