package com.acjs.tpcm.framework.utils;

import org.springframework.beans.BeanUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * 轻量级对象属性拷贝工具类（基于 Spring 内置 {@link BeanUtils#copyProperties} 封装）
 * <p>
 * 解决业务层 Entity ↔ VO / DTO 转换重复编写大量 setter 样板代码的问题，
 * 不引入额外编译期代码生成插件，保持轻量可控、空入参安全。
 * </p>
 */
public final class BeanCopyUtils {

    private BeanCopyUtils() {
    }

    /**
     * 单对象同名同类型属性浅拷贝（source 为 null 时直接返回 null）
     *
     * @param source         源对象
     * @param targetSupplier 目标对象构造器（如 {@code UserVO::new}）
     * @param <S>            源类型
     * @param <T>            目标类型
     * @return 拷贝完成的新目标对象
     */
    public static <S, T> T copy(S source, Supplier<T> targetSupplier) {
        return copy(source, targetSupplier, null);
    }

    /**
     * 单对象属性拷贝并支持自定义后置补充回调（如补充关联名称、状态文案等非同名字段）
     *
     * @param source         源对象
     * @param targetSupplier 目标对象构造器
     * @param afterCopy      可选后置处理回调 {@code (source, target) -> ...}
     */
    public static <S, T> T copy(S source, Supplier<T> targetSupplier, BiConsumer<S, T> afterCopy) {
        if (source == null) {
            return null;
        }
        Objects.requireNonNull(targetSupplier, "targetSupplier 不能为空");
        T target = targetSupplier.get();
        BeanUtils.copyProperties(source, target);
        if (afterCopy != null) {
            afterCopy.accept(source, target);
        }
        return target;
    }

    /**
     * 集合批量对象拷贝（源集合为空返回空列表，自动跳过集合中的 null 元素）
     */
    public static <S, T> List<T> copyList(Collection<S> sources, Supplier<T> targetSupplier) {
        return copyList(sources, targetSupplier, null);
    }

    /**
     * 集合批量对象拷贝并支持逐元素后置回调
     */
    public static <S, T> List<T> copyList(
            Collection<S> sources, Supplier<T> targetSupplier, BiConsumer<S, T> afterCopy) {
        if (sources == null || sources.isEmpty()) {
            return Collections.emptyList();
        }
        Objects.requireNonNull(targetSupplier, "targetSupplier 不能为空");
        List<T> result = new ArrayList<>(sources.size());
        for (S source : sources) {
            if (source != null) {
                result.add(copy(source, targetSupplier, afterCopy));
            }
        }
        return result;
    }
}
