package com.acjs.tpcm.system.domain.vo;

import java.util.List;
import java.util.Set;

/**
 * 当前登录用户信息、分层身份标识、行级数据权限范围、功能权限集合与动态菜单树响应视图。
 * <p>
 * {@code dataScopeAll} 与 {@code dataScopeDeptIds} 仅用于前端表单联动（如灰置超范围数据权限与部门），
 * 最终权限拦截仍由后端 Service 层强制执行 Fail-Closed 校验。
 * </p>
 */
public record CurrentUserInfoVO(
        Long userId,
        Long deptId,
        String deptName,
        String userAccount,
        String userName,
        String phoneNumber,
        String emailAddress,
        String avatarUrl,
        boolean superAdmin,
        boolean builtinSuperAdmin,
        boolean securityGrantAdmin,
        boolean dataScopeAll,
        Set<Long> dataScopeDeptIds,
        boolean passwordChangeRequired,
        Set<String> roleCodes,
        List<String> roleNames,
        Set<String> permCodes,
        List<MenuTreeVO> menus,
        String siteName
) {
}
