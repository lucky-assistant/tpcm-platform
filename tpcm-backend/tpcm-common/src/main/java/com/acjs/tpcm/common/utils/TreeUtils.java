package com.acjs.tpcm.common.utils;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * 高性能通用树形结构构建与操作工具类（O(n) 哈希索引建树，零数据库递归查询）
 * <p>
 * 覆盖能力：
 * 1. {@link #buildTree}：扁平列表 O(n) 一次性组装嵌套父子树，支持可选层级排序器 {@link Comparator} 与环引用防护；
 * 2. {@link #flatten}：将嵌套树按前序深度优先重新拍平为列表；
 * 3. {@link #filter}：按条件对树进行剪枝过滤（子节点命中时自动保留其完整祖先路径，适用于菜单/部门关键词搜索）；
 * 4. {@link #findNode}：按条件在树中查找首个匹配节点；
 * 5. {@link #getParentPath}：提取指定节点从根到自身的完整祖先路径（面包屑导航 / 组织全路径）；
 * 6. {@link #getAllDescendantIds}：一次性收集指定节点及其所有后代子孙 ID 集合（适用于部门数据权限范围与防环校验）。
 * </p>
 */
public final class TreeUtils {

    private TreeUtils() {
    }

    /**
     * 将扁平列表一次性组装为嵌套父子树结构（保持原列表顺序）
     */
    public static <T, ID> List<T> buildTree(
            List<T> flatList,
            ID rootParentId,
            Function<T, ID> idGetter,
            Function<T, ID> parentGetter,
            BiConsumer<T, List<T>> childrenSetter) {
        return buildTree(flatList, rootParentId, idGetter, parentGetter, childrenSetter, null);
    }

    /**
     * 将扁平列表一次性组装为嵌套父子树结构，并按指定比较器对根节点与每层子节点排序
     *
     * @param flatList       扁平节点集合
     * @param rootParentId   顶级根节点的父 ID 值（例如 0L）
     * @param idGetter       提取节点自身 ID 的函数
     * @param parentGetter   提取节点父 ID 的函数
     * @param childrenSetter 将子节点列表挂载到父节点上的设置函数
     * @param comparator     可选排序器（传 null 表示保持原列表顺序）
     * @param <T>            节点对象类型
     * @param <ID>           主键类型（如 Long / String）
     * @return 组装完成的顶级树节点列表
     */
    public static <T, ID> List<T> buildTree(
            List<T> flatList,
            ID rootParentId,
            Function<T, ID> idGetter,
            Function<T, ID> parentGetter,
            BiConsumer<T, List<T>> childrenSetter,
            Comparator<T> comparator) {

        if (flatList == null || flatList.isEmpty()) {
            return Collections.emptyList();
        }

        // 第一遍遍历：建立 ID -> 节点映射，并为每个节点初始化空的子节点桶（自动跳过 null 元素与 null ID）
        Map<ID, T> nodeMap = new LinkedHashMap<>(flatList.size());
        Map<ID, List<T>> childrenBucketMap = new LinkedHashMap<>(flatList.size());
        for (T node : flatList) {
            if (node == null) {
                continue;
            }
            ID id = idGetter.apply(node);
            if (id == null) {
                continue;
            }
            nodeMap.put(id, node);
            childrenBucketMap.put(id, new ArrayList<>());
        }
        if (nodeMap.isEmpty()) {
            return Collections.emptyList();
        }

        // 第二遍遍历：将每个节点挂入对应父节点的桶中，找不到父节点、等于 rootParentId 或自环的归为顶级节点
        List<T> roots = new ArrayList<>();
        for (Map.Entry<ID, T> entry : nodeMap.entrySet()) {
            ID id = entry.getKey();
            T node = entry.getValue();
            ID parentId = parentGetter.apply(node);
            if (Objects.equals(parentId, rootParentId)
                    || Objects.equals(parentId, id)
                    || !nodeMap.containsKey(parentId)) {
                roots.add(node);
            } else {
                childrenBucketMap.get(parentId).add(node);
            }
        }

        // 多节点成环防护（例如 A -> B -> A）：检测所有从 roots 不可达的孤立环分量，断开环入口边并提升为根节点，确保结果森林 100% 无环不丢节点
        Set<ID> reachable = new HashSet<>(nodeMap.size());
        for (T root : roots) {
            markReachable(idGetter.apply(root), childrenBucketMap, idGetter, reachable);
        }
        if (reachable.size() < nodeMap.size()) {
            for (ID candidateId : nodeMap.keySet()) {
                if (reachable.contains(candidateId)) {
                    continue;
                }
                // 沿父指针回溯找到第一个落在环上的节点作为断环点
                Set<ID> chain = new HashSet<>();
                ID cursor = candidateId;
                while (cursor != null && !reachable.contains(cursor) && chain.add(cursor)) {
                    T cursorNode = nodeMap.get(cursor);
                    cursor = (cursorNode == null) ? null : parentGetter.apply(cursorNode);
                }
                ID cycleEntryId = (cursor != null && nodeMap.containsKey(cursor) && !reachable.contains(cursor))
                        ? cursor
                        : candidateId;
                T cycleEntryNode = nodeMap.get(cycleEntryId);
                ID cycleParentId = parentGetter.apply(cycleEntryNode);
                List<T> parentBucket = childrenBucketMap.get(cycleParentId);
                if (parentBucket != null) {
                    parentBucket.remove(cycleEntryNode);
                }
                roots.add(cycleEntryNode);
                markReachable(cycleEntryId, childrenBucketMap, idGetter, reachable);
            }
        }

        if (comparator != null) {
            roots.sort(comparator);
        }

        // 第三遍遍历：按需排序并将子节点桶赋值回各自节点
        for (Map.Entry<ID, T> entry : nodeMap.entrySet()) {
            List<T> children = childrenBucketMap.get(entry.getKey());
            if (comparator != null && children.size() > 1) {
                children.sort(comparator);
            }
            childrenSetter.accept(entry.getValue(), children);
        }

        return roots;
    }

    private static <T, ID> void markReachable(
            ID startId,
            Map<ID, List<T>> childrenBucketMap,
            Function<T, ID> idGetter,
            Set<ID> reachable) {
        Deque<ID> queue = new ArrayDeque<>();
        if (reachable.add(startId)) {
            queue.offer(startId);
        }
        while (!queue.isEmpty()) {
            ID current = queue.poll();
            List<T> children = childrenBucketMap.get(current);
            if (children != null) {
                for (T child : children) {
                    ID childId = idGetter.apply(child);
                    if (childId != null && reachable.add(childId)) {
                        queue.offer(childId);
                    }
                }
            }
        }
    }

    /**
     * 将树形结构按前序深度优先遍历拍平为扁平列表（内置已访问集合防循环引用溢出）
     */
    public static <T> List<T> flatten(List<T> tree, Function<T, List<T>> childrenGetter) {
        if (tree == null || tree.isEmpty()) {
            return Collections.emptyList();
        }
        List<T> result = new ArrayList<>();
        Set<T> visited = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        flattenDfs(tree, childrenGetter, visited, result);
        return result;
    }

    private static <T> void flattenDfs(
            List<T> nodes,
            Function<T, List<T>> childrenGetter,
            Set<T> visited,
            List<T> out) {
        for (T node : nodes) {
            if (node == null || !visited.add(node)) {
                continue;
            }
            out.add(node);
            List<T> children = childrenGetter.apply(node);
            if (children != null && !children.isEmpty()) {
                flattenDfs(children, childrenGetter, visited, out);
            }
        }
    }

    /**
     * 树形剪枝过滤：保留自身满足条件或其任意后代满足条件的节点（自动更新各节点的 children 列表）
     *
     * @param tree           原始树列表
     * @param predicate      节点匹配条件（如按名称模糊搜索）
     * @param childrenGetter 获取子节点列表函数
     * @param childrenSetter 回写过滤后子节点列表函数
     * @return 剪枝后的新顶级节点列表
     */
    public static <T> List<T> filter(
            List<T> tree,
            Predicate<T> predicate,
            Function<T, List<T>> childrenGetter,
            BiConsumer<T, List<T>> childrenSetter) {
        if (tree == null || tree.isEmpty()) {
            return Collections.emptyList();
        }
        Set<T> visited = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        return filterDfs(tree, predicate, childrenGetter, childrenSetter, visited);
    }

    private static <T> List<T> filterDfs(
            List<T> nodes,
            Predicate<T> predicate,
            Function<T, List<T>> childrenGetter,
            BiConsumer<T, List<T>> childrenSetter,
            Set<T> visited) {
        List<T> kept = new ArrayList<>();
        for (T node : nodes) {
            if (node == null || !visited.add(node)) {
                continue;
            }
            List<T> children = childrenGetter.apply(node);
            List<T> filteredChildren = (children == null || children.isEmpty())
                    ? Collections.emptyList()
                    : filterDfs(children, predicate, childrenGetter, childrenSetter, visited);

            if (predicate.test(node) || !filteredChildren.isEmpty()) {
                childrenSetter.accept(node, filteredChildren);
                kept.add(node);
            }
        }
        return kept;
    }

    /**
     * 在树中按条件深度优先查找首个匹配节点
     */
    public static <T> Optional<T> findNode(
            List<T> tree,
            Predicate<T> predicate,
            Function<T, List<T>> childrenGetter) {
        if (tree == null || tree.isEmpty()) {
            return Optional.empty();
        }
        Set<T> visited = Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        Deque<T> stack = new ArrayDeque<>();
        for (int i = tree.size() - 1; i >= 0; i--) {
            if (tree.get(i) != null) {
                stack.push(tree.get(i));
            }
        }
        while (!stack.isEmpty()) {
            T current = stack.pop();
            if (!visited.add(current)) {
                continue;
            }
            if (predicate.test(current)) {
                return Optional.of(current);
            }
            List<T> children = childrenGetter.apply(current);
            if (children != null && !children.isEmpty()) {
                for (int i = children.size() - 1; i >= 0; i--) {
                    if (children.get(i) != null) {
                        stack.push(children.get(i));
                    }
                }
            }
        }
        return Optional.empty();
    }

    /**
     * 从扁平列表中提取指定节点从顶级根到自身（含自身）的完整祖先路径（防脏数据成环）
     */
    public static <T, ID> List<T> getParentPath(
            List<T> flatList,
            ID targetId,
            Function<T, ID> idGetter,
            Function<T, ID> parentGetter) {
        if (flatList == null || flatList.isEmpty() || targetId == null) {
            return Collections.emptyList();
        }
        Map<ID, T> nodeMap = new LinkedHashMap<>(flatList.size());
        for (T node : flatList) {
            if (node == null) {
                continue;
            }
            ID id = idGetter.apply(node);
            if (id != null) {
                nodeMap.put(id, node);
            }
        }
        List<T> path = new ArrayList<>();
        Set<ID> visitedIds = new HashSet<>();
        ID cursorId = targetId;
        while (cursorId != null && visitedIds.add(cursorId)) {
            T node = nodeMap.get(cursorId);
            if (node == null) {
                break;
            }
            path.add(node);
            cursorId = parentGetter.apply(node);
        }
        Collections.reverse(path);
        return path;
    }

    /**
     * 从扁平列表中收集指定节点的所有后代子孙 ID 集合（支持选择是否包含自身）
     */
    public static <T, ID> Set<ID> getAllDescendantIds(
            List<T> flatList,
            ID rootId,
            boolean includeSelf,
            Function<T, ID> idGetter,
            Function<T, ID> parentGetter) {
        if (flatList == null || flatList.isEmpty() || rootId == null) {
            return Collections.emptySet();
        }
        Map<ID, List<ID>> childrenIdMap = new LinkedHashMap<>();
        for (T node : flatList) {
            if (node == null) {
                continue;
            }
            ID id = idGetter.apply(node);
            if (id == null) {
                continue;
            }
            ID parentId = parentGetter.apply(node);
            childrenIdMap.computeIfAbsent(parentId, k -> new ArrayList<>()).add(id);
        }

        Set<ID> result = new LinkedHashSet<>();
        Deque<ID> queue = new ArrayDeque<>();
        Set<ID> visited = new HashSet<>();
        visited.add(rootId);
        queue.offer(rootId);
        if (includeSelf) {
            result.add(rootId);
        }

        while (!queue.isEmpty()) {
            ID current = queue.poll();
            List<ID> childIds = childrenIdMap.get(current);
            if (childIds != null) {
                for (ID childId : childIds) {
                    if (visited.add(childId)) {
                        result.add(childId);
                        queue.offer(childId);
                    }
                }
            }
        }
        return result;
    }

    /**
     * 完整用法演示示例（可直接运行）
     */
    public static void main(String[] args) {
        class DemoNode {
            final Long id;
            final Long parentId;
            final String name;
            List<DemoNode> children = Collections.emptyList();

            DemoNode(Long id, Long parentId, String name) {
                this.id = id;
                this.parentId = parentId;
                this.name = name;
            }

            @Override
            public String toString() {
                return name + (children.isEmpty() ? "" : children);
            }
        }

        List<DemoNode> flat = List.of(
                new DemoNode(1L, 0L, "总公司"),
                new DemoNode(2L, 1L, "研发中心"),
                new DemoNode(3L, 1L, "运营中心"),
                new DemoNode(4L, 2L, "后端架构组")
        );
        List<DemoNode> tree = buildTree(flat, 0L, n -> n.id, n -> n.parentId, (n, c) -> n.children = c);
        System.out.println("构建树结构   : " + tree);
        System.out.println("后代 ID 集合 : " + getAllDescendantIds(flat, 1L, true, n -> n.id, n -> n.parentId));
        System.out.println("祖先路径     : " + getParentPath(flat, 4L, n -> n.id, n -> n.parentId));
    }
}
