package com.acjs.tpcm.system.domain.vo;

import java.util.List;
import java.util.Set;

/**
 * 当前登录用户信息、权限集合与动态菜单树响应视图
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
        boolean passwordChangeRequired,
        Set<String> roleCodes,
        List<String> roleNames,
        Set<String> permCodes,
        List<MenuTreeVO> menus,
        String siteName
) {
}
