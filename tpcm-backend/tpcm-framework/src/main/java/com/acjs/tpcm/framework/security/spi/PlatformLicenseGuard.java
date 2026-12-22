package com.acjs.tpcm.framework.security.spi;

/**
 * 可选的平台级软件授权（License）校验扩展接缝（当前未定型，无实现 Bean 时默认全放行）。
 * <p>
 * 契约说明：
 * 1. {@link #getLicenseState()} 返回 {@link LicenseState#INVALID} 时，仅放行基础认证与授权导入路径；
 * 2. 返回 {@link LicenseState#READ_ONLY} 时，仅放行只读请求（GET/HEAD/OPTIONS）与授权导入路径；
 * 3. {@link #isModuleAllowed(String)} 用于裁剪未获授权的功能模块菜单及拦截对应接口（凌驾于 super_admin 之上）。
 * </p>
 */
public interface PlatformLicenseGuard {

    /**
     * 平台授权运行态
     */
    enum LicenseState {
        /** 有效：正常放行 */
        VALID,
        /** 宽限只读期：仅允许只读查询与授权导入 */
        READ_ONLY,
        /** 无效或已过期：拦截业务接口，仅保留基础登录与授权导入 */
        INVALID
    }

    /**
     * 获取当前平台授权状态（默认 {@link LicenseState#VALID}）。
     */
    default LicenseState getLicenseState() {
        return LicenseState.VALID;
    }

    /**
     * 校验指定授权模块编码是否已获授权（默认放行）。
     */
    default boolean isModuleAllowed(String moduleCode) {
        return true;
    }

    /**
     * 授权受限态（INVALID / READ_ONLY）下是否额外放行指定请求路径（如授权查询、导入接口）。
     */
    default boolean isPathAllowedWhenRestricted(String servletPath, String httpMethod) {
        return false;
    }
}
