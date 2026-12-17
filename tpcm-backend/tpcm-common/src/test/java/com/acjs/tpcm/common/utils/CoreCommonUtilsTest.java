package com.acjs.tpcm.common.utils;

import com.acjs.tpcm.common.enums.TimePrecision;
import org.junit.jupiter.api.Test;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * {@link DateTimeUtils} / {@link JsonUtils} / {@link TreeUtils} / {@link IdUtils} / {@link IpUtils} 综合单元测试
 */
class CoreCommonUtilsTest {

    static class TreeNode {
        Long id;
        Long parentId;
        String name;
        int sort;
        List<TreeNode> children = new ArrayList<>();

        TreeNode(Long id, Long parentId, String name, int sort) {
            this.id = id;
            this.parentId = parentId;
            this.name = name;
            this.sort = sort;
        }
    }

    @Test
    void shouldHandleDateTimeFormattingParsingAndTimezoneConversion() {
        LocalDateTime dt = LocalDateTime.of(2026, 12, 9, 20, 30, 15, 123_456_789);
        assertEquals("2026-12-09 20:30:15", DateTimeUtils.format(dt, TimePrecision.SECOND));
        assertEquals("2026-12-09 20:30:15.123", DateTimeUtils.format(dt, TimePrecision.MILLIS));
        assertEquals("2026-12-09T12:30:15.123Z", DateTimeUtils.toUtcIsoString(dt, TimePrecision.MILLIS));

        LocalDateTime parsedUtc = DateTimeUtils.parseIsoToZone("2026-12-09T12:30:15.123Z", DateTimeUtils.DEFAULT_ZONE);
        assertEquals(LocalDateTime.of(2026, 12, 9, 20, 30, 15, 123_000_000), parsedUtc);
        LocalDateTime parsedLowerZ = DateTimeUtils.parseIsoToZone("2026-12-09T12:30:15z", DateTimeUtils.DEFAULT_ZONE);
        assertEquals(LocalDateTime.of(2026, 12, 9, 20, 30, 15), parsedLowerZ);

        assertEquals(LocalDateTime.of(2026, 12, 9, 0, 0), DateTimeUtils.parseSmart("2026-12-09"));
        assertEquals(LocalDateTime.of(2026, 12, 9, 8, 15), DateTimeUtils.parseSmart("2026/12/09 08:15:00"));
        assertEquals(3, DateTimeUtils.listDatesBetween(LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 3)).size());
        assertEquals(LocalDateTime.of(2026, 12, 9, 7, 30, 15, 123_456_789),
                DateTimeUtils.convertTimezone(dt, ZoneId.of("Asia/Shanghai"), ZoneId.of("America/New_York")));

        // 季度、同日、周末、中文星期、格式校验、年龄与极值
        LocalDate q2Date = LocalDate.of(2026, 5, 16);
        assertEquals(2, DateTimeUtils.getQuarter(q2Date));
        assertEquals(LocalDateTime.of(2026, 4, 1, 0, 0), DateTimeUtils.startOfQuarter(q2Date));
        assertEquals(LocalDate.of(2026, 6, 30), DateTimeUtils.endOfQuarter(q2Date).toLocalDate());
        assertEquals(LocalDateTime.of(2026, 5, 17, 0, 0), DateTimeUtils.startOfNextDay(q2Date));
        assertEquals(LocalDateTime.of(2026, 5, 16, 23, 59, 59, 999_999_999), DateTimeUtils.endOfDay(q2Date));
        assertTrue(DateTimeUtils.isSameDay(dt, LocalDateTime.of(2026, 12, 9, 1, 0)));
        assertTrue(DateTimeUtils.isWeekend(q2Date)); // 2026-05-16 周六
        assertEquals("星期六", DateTimeUtils.getChineseDayOfWeek(q2Date));
        assertTrue(DateTimeUtils.isValidDate("2026-12-09", DateTimeUtils.PATTERN_DATE));
        assertTrue(DateTimeUtils.isValidDate("2024-02-29", DateTimeUtils.PATTERN_DATE));
        assertFalse(DateTimeUtils.isValidDate("2026-02-29", DateTimeUtils.PATTERN_DATE));
        assertFalse(DateTimeUtils.isValidDate("2026-02-30", DateTimeUtils.PATTERN_DATE));
        assertFalse(DateTimeUtils.isValidDate("2026-13-40", DateTimeUtils.PATTERN_DATE));
        assertTrue(DateTimeUtils.isValidDateTime("2026-12-09 20:30:15", DateTimeUtils.PATTERN_STANDARD));
        assertFalse(DateTimeUtils.isValidDateTime("2026-02-30 12:00:00", DateTimeUtils.PATTERN_STANDARD));
        assertEquals(26, DateTimeUtils.calculateAge(LocalDate.of(2000, 1, 1), LocalDate.of(2026, 5, 16)));
        assertEquals(0, DateTimeUtils.calculateAge(LocalDate.of(2030, 1, 1), LocalDate.of(2026, 5, 16)));
        assertEquals(dt, DateTimeUtils.max(dt, LocalDateTime.of(2026, 1, 1, 0, 0)));
        assertEquals(LocalDateTime.of(2026, 1, 1, 0, 0), DateTimeUtils.min(dt, LocalDateTime.of(2026, 1, 1, 0, 0)));
    }

    @Test
    void shouldSerializeAndDeserializeJsonWithLongSafetyAndGenerics() {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", 1862519283746519041L);
        payload.put("name", "admin");
        payload.put("empty", null);

        String webJson = JsonUtils.toWebSafeJson(payload);
        assertTrue(webJson.contains("\"id\":\"1862519283746519041\""));
        assertFalse(JsonUtils.toJsonIgnoreNull(payload).contains("empty"));
        assertEquals("\"hello\"", JsonUtils.toJson("hello"));
        assertEquals("hello", JsonUtils.deepCopy("hello", String.class));

        String nested = "{\"group\":[{\"k\":\"v\"}]}";
        Map<String, List<Map<String, String>>> parsed = JsonUtils.parseObject(
                nested, new TypeReference<>() {});
        assertEquals("v", parsed.get("group").get(0).get("k"));

        JsonNode tree = JsonUtils.readTree("{\"user\":{\"age\":28,\"bigId\":1862519283746519041,\"tags\":[\"a\"]}}");
        assertEquals(28, JsonUtils.getInt(tree, "user.age"));
        assertEquals(1862519283746519041L, JsonUtils.getLong(tree, "user.bigId"));
        // Jackson 3 安全防崩溃回归：容器节点或超 int 范围大数不得抛出 JsonNodeException，应返回 null
        assertNull(JsonUtils.getString(tree, "user"));
        assertNull(JsonUtils.getString(tree, "user.tags"));
        assertNull(JsonUtils.getInt(tree, "user.bigId"));
        assertNull(JsonUtils.getLong(tree, "user.tags"));
        assertTrue(JsonUtils.isValidJson(nested));
        assertFalse(JsonUtils.isValidJson("{broken"));
        assertFalse(JsonUtils.isValidJson("{\"a\":1} trailing_garbage"));
        // ApiResult.isSuccess() 须加 @JsonIgnore，不得污染外发 JSON 契约
        String apiJson = JsonUtils.toJson(com.acjs.tpcm.common.model.ApiResult.ok("pong"));
        assertFalse(apiJson.contains("\"success\""));
        String pretty = JsonUtils.formatJson(nested);
        assertTrue(pretty.contains("\n"));
        assertEquals(nested, JsonUtils.compressJson(pretty));
    }

    @Test
    void shouldBuildFlattenFilterAndTraverseTree() {
        List<TreeNode> flat = List.of(
                new TreeNode(1L, 0L, "总部", 1),
                new TreeNode(2L, 1L, "研发部", 2),
                new TreeNode(3L, 1L, "财务部", 1),
                new TreeNode(4L, 2L, "Java组", 1)
        );
        List<TreeNode> tree = TreeUtils.buildTree(
                flat, 0L, n -> n.id, n -> n.parentId, (n, c) -> n.children = c,
                Comparator.comparingInt(n -> n.sort));
        assertEquals(1, tree.size());
        assertEquals("财务部", tree.get(0).children.get(0).name);
        assertEquals(4, TreeUtils.flatten(tree, n -> n.children).size());
        assertEquals(Set.of(1L, 2L, 3L, 4L),
                TreeUtils.getAllDescendantIds(flat, 1L, true, n -> n.id, n -> n.parentId));

        // 多节点成环脏数据（A <-> B）+ null 元素：必须断环不丢节点且可正常拍平不死循环
        List<TreeNode> cyclic = new ArrayList<>();
        cyclic.add(null);
        cyclic.add(new TreeNode(10L, 20L, "环节点A", 1));
        cyclic.add(new TreeNode(20L, 10L, "环节点B", 2));
        List<TreeNode> brokenRoots = TreeUtils.buildTree(
                cyclic, 0L, n -> n.id, n -> n.parentId, (n, c) -> n.children = c);
        assertEquals(1, brokenRoots.size());
        assertEquals(2, TreeUtils.flatten(brokenRoots, n -> n.children).size());
        // 含 null ID 的脏节点不应引发 NPE
        List<TreeNode> dirtyFlat = new ArrayList<>(flat);
        dirtyFlat.add(new TreeNode(null, 1L, "脏节点", 9));
        assertEquals(Set.of(1L, 2L, 3L, 4L),
                TreeUtils.getAllDescendantIds(dirtyFlat, 1L, true, n -> n.id, n -> n.parentId));
        assertEquals(3, TreeUtils.getParentPath(flat, 4L, n -> n.id, n -> n.parentId).size());

        List<TreeNode> filtered = TreeUtils.filter(tree, n -> n.name.contains("Java"), n -> n.children, (n, c) -> n.children = c);
        assertEquals(1, filtered.size());
        assertEquals(1, filtered.get(0).children.size());
        assertEquals("Java组", filtered.get(0).children.get(0).children.get(0).name);
    }

    @Test
    void shouldGenerateUniqueIdsAndMatchIpRules() {
        Set<Long> ids = new HashSet<>();
        for (int i = 0; i < 200; i++) {
            ids.add(IdUtils.nextSnowflakeId());
        }
        assertEquals(200, ids.size());
        assertEquals(32, IdUtils.simpleUuid().length());
        assertTrue(IdUtils.bizNo("ORD").startsWith("ORD"));

        assertTrue(IpUtils.isInternalIp("192.168.1.10"));
        assertTrue(IpUtils.isInternalIp("fd12:3456:789a::1"));
        assertFalse(IpUtils.isInternalIp("8.8.8.8"));
        assertFalse(IpUtils.isInternalIp("evil.invalid.host"));
        assertTrue(IpUtils.isValidIpv6("2001:db8::1"));
        assertTrue(IpUtils.isValidIpv6("::1"));
        assertTrue(IpUtils.isValidIpv6("::ffff:192.168.1.1"));
        assertFalse(IpUtils.isValidIpv6("a1:bad.invalid"));
        assertFalse(IpUtils.isValidIpv6("a:b:c"));
        assertFalse(IpUtils.isValidIpv6("2001::db8::1"));
        assertEquals("192.168.1.5", IpUtils.longToIpv4(IpUtils.ipv4ToLong("192.168.1.5")));
        assertTrue(IpUtils.matchWhitelist("192.168.1.88", "127.0.0.1, 192.168.1.0/24"));
        assertTrue(IpUtils.matchWhitelist("::1", "::1/128"));
        assertTrue(IpUtils.matchWhitelist("::1", "127.0.0.1"));
        assertFalse(IpUtils.matchWhitelist("192.168.2.88", "127.0.0.1, 192.168.1.0/24"));
        // 公网直连绝不信任伪造 X-Forwarded-For
        assertEquals("1.2.3.4", IpUtils.extractClientIp(h -> "127.0.0.1", "1.2.3.4"));
        // 内网代理直连信任 X-Real-IP
        assertEquals("203.0.113.5", IpUtils.extractClientIp(
                h -> "X-Real-IP".equals(h) ? "203.0.113.5" : null, "127.0.0.1"));
    }
}
