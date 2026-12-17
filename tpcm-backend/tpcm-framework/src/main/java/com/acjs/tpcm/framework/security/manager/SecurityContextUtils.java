package com.acjs.tpcm.framework.security.manager;
import com.acjs.tpcm.framework.security.model.LoginUser;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * 当前请求安全上下文便捷提取工具类
 */
public final class SecurityContextUtils {

    private SecurityContextUtils() {
    }

    /**
     * 获取当前已登录用户对象（未登录或匿名接口中返回 null）
     */
    public static LoginUser getLoginUser() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof LoginUser loginUser) {
            return loginUser;
        }
        return null;
    }

    /**
     * 获取当前登录用户主键 ID（未登录返回 null）
     */
    public static Long getCurrentUserId() {
        LoginUser user = getLoginUser();
        return user == null ? null : user.getUserId();
    }

    /**
     * 获取当前登录账号 userAccount（未登录返回 null）
     */
    public static String getCurrentUserAccount() {
        LoginUser user = getLoginUser();
        return user == null ? null : user.getUserAccount();
    }

    /**
     * 判断当前登录人是否为超级管理员
     */
    public static boolean isSuperAdmin() {
        LoginUser user = getLoginUser();
        return user != null && user.isSuperAdmin();
    }
}
