package com.acjs.tpcm.framework.security.manager;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.toolkit.support.SFunction;
import com.acjs.tpcm.framework.security.model.LoginUser;

import java.util.Set;

/**
 * 透明轻量级行级数据权限（DataScope）条件拼接工具
 * <p>
 * 设计理念：摒弃黑盒 SQL 语法树改写插件，在需要数据隔离的业务查询上显式调用本工具方法，
 * 直接基于 {@link LoginUser} 登录态中的角色数据范围并集拼接类型安全的 {@link LambdaQueryWrapper} 条件，
 * 100% 兼容 MySQL / PostgreSQL 且排查一目了然。
 * </p>
 */
public final class DataScopeHelper {

    public static final int SCOPE_ALL = 1;
    public static final int SCOPE_CUSTOM_DEPT = 2;
    public static final int SCOPE_DEPT_AND_CHILD = 3;
    public static final int SCOPE_DEPT_ONLY = 4;
    public static final int SCOPE_SELF_ONLY = 5;

    private DataScopeHelper() {
    }

    /**
     * 对业务查询条件附加当前登录人的行级数据权限过滤
     *
     * @param wrapper       目标查询条件
     * @param deptIdColumn  实体中归属部门 ID 字段引用（如 {@code SysUser::getDeptId}）
     * @param ownerIdColumn 实体中归属人/创建人 ID 字段引用（如 {@code SysUser::getId} 或 {@code BaseEntity::getCreateBy}）
     */
    public static <T> void apply(
            LambdaQueryWrapper<T> wrapper,
            SFunction<T, Long> deptIdColumn,
            SFunction<T, Long> ownerIdColumn) {
        LoginUser loginUser = SecurityContextUtils.getLoginUser();
        if (loginUser == null) {
            // 安全 Fail-Closed：无登录主体（如 OpenAPI / 异步线程）不得放行全表数据
            wrapper.apply("1 = 0");
            return;
        }
        if (loginUser.isSuperAdmin() || loginUser.isDataScopeAll()) {
            return;
        }

        Set<Long> allowedDeptIds = loginUser.getDataScopeDeptIds();
        boolean hasDepts = allowedDeptIds != null && !allowedDeptIds.isEmpty();
        boolean selfOnly = loginUser.isDataScopeSelfOnly();
        Long currentUserId = loginUser.getUserId();

        if (hasDepts && selfOnly && deptIdColumn != null && ownerIdColumn != null && currentUserId != null) {
            wrapper.and(w -> w.in(deptIdColumn, allowedDeptIds).or().eq(ownerIdColumn, currentUserId));
        } else if (hasDepts && deptIdColumn != null) {
            wrapper.in(deptIdColumn, allowedDeptIds);
        } else if (selfOnly && ownerIdColumn != null && currentUserId != null) {
            wrapper.eq(ownerIdColumn, currentUserId);
        } else {
            // 既无可用部门范围也未授权仅本人范围时，安全兜底返回空结果
            wrapper.apply("1 = 0");
        }
    }
}
