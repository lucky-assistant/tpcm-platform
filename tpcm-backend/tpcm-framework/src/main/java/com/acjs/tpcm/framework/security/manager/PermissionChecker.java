package com.acjs.tpcm.framework.security.manager;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.framework.security.spi.PermLicenseChecker;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.Set;
import java.util.function.Supplier;

/**
 * 极简 RBAC 权限码校验组件（注册 Bean 名为 {@code perm}，供 Controller 上 {@code @PreAuthorize("@perm.has('sys:user:create')")} 调用）
 * <p>
 * 规则：
 * 1. 若注入了平台授权桥接 {@link PermLicenseChecker}，则先于超管放行校验目标权限所属模块是否已获授权；
 * 2. 若当前登录人拥有 {@code super_admin} 超级管理员角色，默认放行一切已授权模块的权限校验（研发加新功能无需手动赋权即可测试）；
 * 3. 否则精确检查当前用户持有的权限码集合 {@code permCodes} 是否包含目标标识。
 * </p>
 */
@Component("perm")
public class PermissionChecker {

    private final Supplier<PermLicenseChecker> permLicenseCheckerSupplier;

    public PermissionChecker() {
        this(() -> null);
    }

    public PermissionChecker(PermLicenseChecker permLicenseChecker) {
        this(() -> permLicenseChecker);
    }

    @Autowired
    public PermissionChecker(ObjectProvider<PermLicenseChecker> permLicenseCheckerProvider) {
        this(permLicenseCheckerProvider == null ? () -> null : permLicenseCheckerProvider::getIfAvailable);
    }

    private PermissionChecker(Supplier<PermLicenseChecker> permLicenseCheckerSupplier) {
        this.permLicenseCheckerSupplier = permLicenseCheckerSupplier;
    }

    /**
     * 校验当前用户是否具备指定单个权限码（安全 Fail-Closed：未登录、空权限码或未获模块授权一律拒绝）
     */
    public boolean has(String requiredPerm) {
        LoginUser loginUser = SecurityContextUtils.getLoginUser();
        if (loginUser == null || requiredPerm == null || requiredPerm.isBlank()) {
            return false;
        }
        String trimmedPerm = requiredPerm.trim();
        PermLicenseChecker licenseChecker = permLicenseCheckerSupplier.get();
        if (licenseChecker != null && !licenseChecker.isPermLicensed(trimmedPerm)) {
            return false;
        }
        if (loginUser.isSuperAdmin()) {
            return true;
        }
        Set<String> perms = loginUser.getPermCodes();
        return perms != null && (perms.contains(LoginUser.ALL_PERMISSION_WILDCARD) || perms.contains(trimmedPerm));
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
