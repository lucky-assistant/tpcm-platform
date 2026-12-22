package com.acjs.tpcm.framework.security.spi;

/**
 * 框架层与系统菜单模块间的权限码授权桥接接口（避免 tpcm-framework 反向依赖 tpcm-system）。
 */
public interface PermLicenseChecker {

    /**
     * 判断指定权限标识码所属功能模块是否已获平台授权。
     */
    boolean isPermLicensed(String permCode);
}
