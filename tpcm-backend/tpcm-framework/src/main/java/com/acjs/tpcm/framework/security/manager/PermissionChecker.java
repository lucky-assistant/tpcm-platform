package com.acjs.tpcm.framework.security.manager;
import com.acjs.tpcm.framework.security.model.LoginUser;

import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * 极简 RBAC 权限码校验组件（注册 Bean 名为 {@code perm}，供 Controller 上 {@code @PreAuthorize("@perm.has('sys:user:create')")} 调用）
 * <p>
 * 规则：
 * 1. 若当前登录人拥有 {@code super_admin} 超级管理员角色，默认放行一切权限校验（研发加新功能无需手动赋权即可测试）；
 * 2. 否则精确检查当前用户持有的权限码集合 {@code permCodes} 是否包含目标标识。
 * </p>
 */
@Component("perm")
public class PermissionChecker {

    /**
     * 校验当前用户是否具备指定单个权限码（安全 Fail-Closed：未登录或空权限码一律拒绝）
     */
    public boolean has(String requiredPerm) {
        LoginUser loginUser = SecurityContextUtils.getLoginUser();
        if (loginUser == null || requiredPerm == null || requiredPerm.isBlank()) {
            return false;
        }
        if (loginUser.isSuperAdmin()) {
            return true;
        }
        Set<String> perms = loginUser.getPermCodes();
        return perms != null && (perms.contains(LoginUser.ALL_PERMISSION_WILDCARD) || perms.contains(requiredPerm.trim()));
    }

    /**
     * 校验当前用户是否具备给定多个权限码中的任意一个（安全 Fail-Closed：未登录或空数组一律拒绝）
     */
    public boolean hasAny(String... anyPerms) {
        LoginUser loginUser = SecurityContextUtils.getLoginUser();
        if (loginUser == null || anyPerms == null || anyPerms.length == 0) {
            return false;
        }
        for (String p : anyPerms) {
            if (p != null && !p.isBlank() && has(p)) {
                return true;
            }
        }
        return false;
    }
}
