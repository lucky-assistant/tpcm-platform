package com.acjs.tpcm.common.model;

import com.acjs.tpcm.common.utils.JsonUtils;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link PageResult} 黄金 7 字段派生计算与 JSON 序列化回归测试
 */
class PageResultTest {

    @Test
    void shouldComputePagesAndNavigationFlagsCorrectly() {
        // 空列表
        PageResult<String> empty = PageResult.empty(1, 10);
        assertEquals(0L, empty.getPages());
        assertFalse(empty.isHasPrevious());
        assertFalse(empty.isHasNext());

        // 首页（总 25 条，每页 10 条 -> 共 3 页）
        PageResult<String> first = PageResult.of(List.of("a", "b"), 25, 1, 10);
        assertEquals(3L, first.getPages());
        assertFalse(first.isHasPrevious());
        assertTrue(first.isHasNext());

        // 中间页
        PageResult<String> middle = PageResult.of(List.of("c"), 25, 2, 10);
        assertEquals(3L, middle.getPages());
        assertTrue(middle.isHasPrevious());
        assertTrue(middle.isHasNext());

        // 末页（整除边界：20 条每页 10 条 -> 共 2 页）
        PageResult<String> last = PageResult.of(List.of("d"), 20, 2, 10);
        assertEquals(2L, last.getPages());
        assertTrue(last.isHasPrevious());
        assertFalse(last.isHasNext());

        // 超尾页与非法 pageSize 保护
        PageResult<String> zeroSize = PageResult.of(List.of(), 20, 1, 0);
        assertEquals(0L, zeroSize.getPages());
        assertFalse(zeroSize.isHasPrevious());
        assertFalse(zeroSize.isHasNext());
    }

    @Test
    void shouldRoundTripSerializeAndDeserializeJson() {
        PageResult<String> original = PageResult.of(List.of("item1", "item2"), 25, 2, 10);
        String json = JsonUtils.toJson(original);
        assertTrue(json.contains("\"pages\":3"));
        assertTrue(json.contains("\"hasPrevious\":true"));
        assertTrue(json.contains("\"hasNext\":true"));

        PageResult<String> restored = JsonUtils.parseObject(json, new TypeReference<>() {});
        assertEquals(2, restored.getRecords().size());
        assertEquals(3L, restored.getPages());
        assertTrue(restored.isHasPrevious());
        assertTrue(restored.isHasNext());
    }
}
