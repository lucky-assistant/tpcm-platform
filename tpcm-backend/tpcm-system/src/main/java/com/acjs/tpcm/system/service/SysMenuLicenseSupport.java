package com.acjs.tpcm.system.service;

import com.acjs.tpcm.common.utils.StringUtils;
import com.acjs.tpcm.framework.security.spi.PermLicenseChecker;
import com.acjs.tpcm.framework.security.spi.PlatformLicenseGuard;
import com.acjs.tpcm.framework.security.spi.PlatformLicenseGuard.LicenseState;
import com.acjs.tpcm.system.domain.entity.SysMenu;
import com.acjs.tpcm.system.mapper.SysMenuMapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * 菜单与权限码的平台授权模块裁剪支持（实现 {@link PermLicenseChecker} 桥接框架层）。
 * <p>
 * 规则：
 * 1. 无 {@link PlatformLicenseGuard} 实现 Bean 时处于未激活直通态（零额外 DB 查询，兼容现有开发与测试）；
 * 2. 沿祖先链路继承 {@code licenseModule}：整棵目录标码即可整组控，目录留空仅在二级菜单标码即可单菜单控；
 * 3. {@code filterByLicense} 仅按 {@link PlatformLicenseGuard#isModuleAllowed(String)} 过滤，
 *    不因 {@link LicenseState#INVALID} 隐藏 {@code license_module == null} 的基础菜单（确保授权导入页仍可访问）。
 * </p>
 */
@Component
public class SysMenuLicenseSupport implements PermLicenseChecker {

    private static final int MAX_TREE_DEPTH = 32;
    private static final SysMenuLicenseSupport NOOP_INSTANCE = new SysMenuLicenseSupport(null, () -> null);

    private final SysMenuMapper menuMapper;
    private final Supplier<PlatformLicenseGuard> licenseGuardSupplier;

    /**
     * 懒加载缓存：permCode -> 各启用菜单链路所需的 licenseModule 集合列表（同一 permCode 绑定多菜单时取 OR）
     */
    private volatile Map<String, List<Set<String>>> permModulesCache;

    @Autowired
    public SysMenuLicenseSupport(
            SysMenuMapper menuMapper,
            ObjectProvider<PlatformLicenseGuard> licenseGuardProvider) {
        this(menuMapper, licenseGuardProvider == null ? () -> null : licenseGuardProvider::getIfAvailable);
    }

    public SysMenuLicenseSupport(SysMenuMapper menuMapper, PlatformLicenseGuard licenseGuard) {
        this(menuMapper, () -> licenseGuard);
    }

    private SysMenuLicenseSupport(SysMenuMapper menuMapper, Supplier<PlatformLicenseGuard> licenseGuardSupplier) {
        this.menuMapper = menuMapper;
        this.licenseGuardSupplier = licenseGuardSupplier;
    }

    /**
     * 返回始终不激活的空实现，供保留的旧构造函数兜底（零 DB 查询）。
     */
    public static SysMenuLicenseSupport noop() {
        return NOOP_INSTANCE;
    }

    public boolean isActive() {
        return licenseGuardSupplier.get() != null;
    }

    /**
     * 按当前平台授权过滤菜单列表（支持祖先模块编码继承，防止父目录未授权时子节点泄漏）。
     */
    public List<SysMenu> filterByLicense(List<SysMenu> menus) {
        if (menus == null || menus.isEmpty()) {
            return Collections.emptyList();
        }
        PlatformLicenseGuard guard = licenseGuardSupplier.get();
        if (guard == null) {
            return menus;
        }
        Map<Long, SysMenu> byId = indexMenusById(menus);
        List<SysMenu> allowed = new ArrayList<>(menus.size());
        for (SysMenu menu : menus) {
            if (isNodeChainAllowed(menu, byId, guard)) {
                allowed.add(menu);
            }
        }
        return allowed;
    }

    public boolean isMenuLicensed(Long menuId) {
        if (menuId == null) {
            return true;
        }
        PlatformLicenseGuard guard = licenseGuardSupplier.get();
        if (guard == null || menuMapper == null) {
            return true;
        }
        Map<Long, SysMenu> byId = loadAllMenusById();
        SysMenu node = byId.get(menuId);
        if (node == null) {
            return true;
        }
        return isNodeChainAllowed(node, byId, guard);
    }

    public boolean areAllMenusLicensed(Collection<Long> menuIds) {
        if (menuIds == null || menuIds.isEmpty()) {
            return true;
        }
        PlatformLicenseGuard guard = licenseGuardSupplier.get();
        if (guard == null || menuMapper == null) {
            return true;
        }
        Map<Long, SysMenu> byId = loadAllMenusById();
        for (Long id : menuIds) {
            if (id == null) {
                continue;
            }
            SysMenu node = byId.get(id);
            if (node != null && !isNodeChainAllowed(node, byId, guard)) {
                return false;
            }
        }
        return true;
    }

    public boolean isModuleAllowed(String moduleCode) {
        String normalized = StringUtils.trimToNull(moduleCode);
        if (normalized == null) {
            return true;
        }
        PlatformLicenseGuard guard = licenseGuardSupplier.get();
        if (guard == null) {
            return true;
        }
        return guard.isModuleAllowed(normalized);
    }

    @Override
    public boolean isPermLicensed(String permCode) {
        PlatformLicenseGuard guard = licenseGuardSupplier.get();
        if (guard == null) {
            return true;
        }
        String normalizedPerm = StringUtils.trimToNull(permCode);
        if (normalizedPerm == null) {
            return false;
        }
        if (guard.getLicenseState() == LicenseState.INVALID) {
            return false;
        }
        Map<String, List<Set<String>>> cache = getOrLoadPermModulesCache();
        List<Set<String>> chains = cache.get(normalizedPerm);
        // 未绑定菜单的内部权限码不误杀
        if (chains == null || chains.isEmpty()) {
            return true;
        }
        for (Set<String> requiredModules : chains) {
            if (requiredModules.stream().allMatch(guard::isModuleAllowed)) {
                return true;
            }
        }
        return false;
    }

    public void evictCache() {
        this.permModulesCache = null;
    }

    private Map<String, List<Set<String>>> getOrLoadPermModulesCache() {
        Map<String, List<Set<String>>> local = this.permModulesCache;
        if (local != null) {
            return local;
        }
        synchronized (this) {
            if (this.permModulesCache != null) {
                return this.permModulesCache;
            }
            if (menuMapper == null) {
                this.permModulesCache = Collections.emptyMap();
                return this.permModulesCache;
            }
            List<SysMenu> enabledMenus = SysMenuService.filterWithEnabledAncestors(
                    menuMapper.selectList(new LambdaQueryWrapper<SysMenu>().eq(SysMenu::getStatusFlag, 1)));
            Map<Long, SysMenu> byId = indexMenusById(enabledMenus);
            Map<String, List<Set<String>>> built = new HashMap<>();
            for (SysMenu menu : enabledMenus) {
                String perm = StringUtils.trimToNull(menu.getPermCode());
                if (perm == null) {
                    continue;
                }
                Set<String> requiredModules = collectRequiredModules(menu, byId);
                if (requiredModules != null) {
                    built.computeIfAbsent(perm, k -> new ArrayList<>()).add(requiredModules);
                }
            }
            this.permModulesCache = built;
            return built;
        }
    }

    private Map<Long, SysMenu> loadAllMenusById() {
        List<SysMenu> all = menuMapper.selectList(new LambdaQueryWrapper<SysMenu>()
                .select(SysMenu::getId, SysMenu::getParentId, SysMenu::getLicenseModule));
        return indexMenusById(all);
    }

    private Map<Long, SysMenu> indexMenusById(List<SysMenu> menus) {
        Map<Long, SysMenu> byId = new HashMap<>(menus.size());
        for (SysMenu m : menus) {
            if (m != null && m.getId() != null) {
                byId.put(m.getId(), m);
            }
        }
        return byId;
    }

    /**
     * 沿祖先链路收集必需的 licenseModule 集合；若父节点缺失或存在环/超深，返回 {@code null} 按 Fail-Closed 拒绝。
     */
    private Set<String> collectRequiredModules(SysMenu start, Map<Long, SysMenu> byId) {
        Set<String> required = new LinkedHashSet<>();
        Set<Long> visited = new HashSet<>();
        SysMenu cur = start;
        int guard = 0;
        while (cur != null) {
            if (guard++ >= MAX_TREE_DEPTH || (cur.getId() != null && !visited.add(cur.getId()))) {
                return null;
            }
            String moduleCode = StringUtils.trimToNull(cur.getLicenseModule());
            if (moduleCode != null) {
                required.add(moduleCode);
            }
            Long pid = cur.getParentId();
            if (pid == null || pid == 0L) {
                return required;
            }
            cur = byId.get(pid);
            if (cur == null) {
                return null;
            }
        }
        return required;
    }

    private boolean isNodeChainAllowed(SysMenu start, Map<Long, SysMenu> byId, PlatformLicenseGuard guard) {
        Set<String> required = collectRequiredModules(start, byId);
        if (required == null) {
            return false;
        }
        for (String mod : required) {
            if (!guard.isModuleAllowed(mod)) {
                return false;
            }
        }
        return true;
    }
}
