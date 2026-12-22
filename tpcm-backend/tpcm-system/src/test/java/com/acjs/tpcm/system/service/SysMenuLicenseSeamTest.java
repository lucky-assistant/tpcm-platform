package com.acjs.tpcm.system.service;

import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.framework.security.manager.DataScopeHelper;
import com.acjs.tpcm.framework.security.manager.PermissionChecker;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.framework.security.spi.PlatformLicenseGuard;
import com.acjs.tpcm.system.domain.dto.MenuSaveDTO;
import com.acjs.tpcm.system.domain.dto.RoleGrantPermDTO;
import com.acjs.tpcm.system.domain.entity.SysMenu;
import com.acjs.tpcm.system.domain.entity.SysRole;
import com.acjs.tpcm.system.domain.entity.SysRoleDept;
import com.acjs.tpcm.system.domain.entity.SysRoleMenu;
import com.acjs.tpcm.system.domain.entity.SysUserRole;
import com.acjs.tpcm.system.domain.vo.MenuTreeVO;
import com.acjs.tpcm.system.domain.vo.PermTreeVO;
import com.acjs.tpcm.system.mapper.SysMenuMapper;
import com.acjs.tpcm.system.mapper.SysRoleDeptMapper;
import com.acjs.tpcm.system.mapper.SysRoleMapper;
import com.acjs.tpcm.system.mapper.SysRoleMenuMapper;
import com.acjs.tpcm.system.mapper.SysUserRoleMapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 菜单授权模块编码（license_module）预留接缝单元测试：
 * 覆盖默认直通、整组控（目录标码）、单菜单控（二级菜单标码）、空目录自动裁剪、超管拦截及防越权。
 */
@ExtendWith(MockitoExtension.class)
class SysMenuLicenseSeamTest {

    @Mock
    private SysMenuMapper menuMapper;
    @Mock
    private SysRoleMapper roleMapper;
    @Mock
    private SysRoleMenuMapper roleMenuMapper;
    @Mock
    private SysRoleDeptMapper roleDeptMapper;
    @Mock
    private SysUserRoleMapper userRoleMapper;
    @Mock
    private SysDeptService deptService;
    @Mock
    private TokenSessionManager tokenSessionManager;

    private List<SysMenu> sampleMenus;
    private Set<String> allowedModules;
    private PlatformLicenseGuard mutableGuard;
    private SysMenuLicenseSupport licenseSupport;
    private SysMenuService menuService;
    private SysRolePermService rolePermService;
    private PermissionChecker permissionChecker;

    @BeforeAll
    static void initTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysMenu.class);
        TableInfoHelper.initTableInfo(assistant, SysRole.class);
        TableInfoHelper.initTableInfo(assistant, SysRoleMenu.class);
        TableInfoHelper.initTableInfo(assistant, SysRoleDept.class);
        TableInfoHelper.initTableInfo(assistant, SysUserRole.class);
    }

    @BeforeEach
    void setUp() {
        // 构造菜单树：
        // - 系统核心管理 (30100, licenseModule=null)
        //   - 用户管理 (30110, licenseModule=null)
        //   - 第三方应用凭证 (30150, licenseModule=MOD_OPENAPI) [单菜单控]
        //     - 创建凭证 (30151, licenseModule=null)
        // - 安全审计中心 (30200, licenseModule=MOD_AUDIT) [整组控]
        //   - 审计日志查询 (30210, licenseModule=null)
        //     - 导出审计日志 (30211, licenseModule=null)
        // - 策略中心 (30300, licenseModule=null) [全部子菜单未授权时应作为空目录裁掉]
        //   - 进程采集生策 (30310, licenseModule=MOD_BEHAVIOR)
        sampleMenus = List.of(
                menu(30100L, 0L, "系统核心管理", 1, "sys:dir:manage", null),
                menu(30110L, 30100L, "用户管理", 2, "sys:user:view", null),
                menu(30150L, 30100L, "第三方应用凭证", 2, "sys:openapp:view", "MOD_OPENAPI"),
                menu(30151L, 30150L, "创建凭证", 3, "sys:openapp:create", null),
                menu(30200L, 0L, "安全审计中心", 1, "sys:dir:audit", "MOD_AUDIT"),
                menu(30210L, 30200L, "审计日志查询", 2, "sys:audit:view", null),
                menu(30211L, 30210L, "导出审计日志", 3, "sys:audit:export", null),
                menu(30300L, 0L, "策略中心", 1, "biz:dir:policy", null),
                menu(30310L, 30300L, "进程采集生策", 2, "biz:behavior:view", "MOD_BEHAVIOR")
        );

        allowedModules = new HashSet<>();
        mutableGuard = new PlatformLicenseGuard() {
            @Override
            public boolean isModuleAllowed(String moduleCode) {
                return allowedModules.contains(moduleCode);
            }
        };
        licenseSupport = new SysMenuLicenseSupport(menuMapper, mutableGuard);
        menuService = new SysMenuService(
                menuMapper, roleMenuMapper, userRoleMapper, roleMapper, tokenSessionManager, licenseSupport);
        rolePermService = new SysRolePermService(
                roleMapper, menuMapper, roleMenuMapper, roleDeptMapper, userRoleMapper,
                deptService, tokenSessionManager, licenseSupport);
        permissionChecker = new PermissionChecker(licenseSupport);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void noopLicenseSupportShouldAllowAllWithoutDbQueries() {
        SysMenuLicenseSupport noop = SysMenuLicenseSupport.noop();
        assertFalse(noop.isActive());
        assertSame(sampleMenus, noop.filterByLicense(sampleMenus));
        assertTrue(noop.isPermLicensed("sys:audit:export"));
        assertTrue(noop.isMenuLicensed(30200L));
        assertTrue(noop.areAllMenusLicensed(List.of(30200L, 30150L)));
        verifyNoInteractions(menuMapper);
    }

    @Test
    void groupLevelModuleShouldHideWholeDirectoryAndBlockSuperAdminUntilLicensed() {
        loginAsSuperAdmin();
        when(menuMapper.selectList(any())).thenReturn(sampleMenus);

        // 1. MOD_AUDIT 未授权：导航树、管理树、角色权限树均裁剪整棵审计目录，且拦截 super_admin 接口权限
        List<MenuTreeVO> navBefore = menuService.buildUserNavMenuTree(10001L, true);
        assertFalse(flattenMenuIds(navBefore).contains(30200L));
        assertFalse(flattenMenuIds(navBefore).contains(30210L));

        List<MenuTreeVO> manageBefore = menuService.listManageMenuTree(null);
        assertFalse(flattenMenuIds(manageBefore).contains(30200L));

        List<PermTreeVO> permBefore = rolePermService.listFullPermTree();
        assertFalse(flattenPermIds(permBefore).contains(30200L));
        assertFalse(flattenPermIds(permBefore).contains(30211L));

        assertFalse(permissionChecker.has("sys:audit:export"));
        assertTrue(permissionChecker.has("sys:user:view"));

        // 2. 放开 MOD_AUDIT 后全部恢复
        allowedModules.add("MOD_AUDIT");
        List<MenuTreeVO> navAfter = menuService.buildUserNavMenuTree(10001L, true);
        assertTrue(flattenMenuIds(navAfter).contains(30200L));
        assertTrue(flattenMenuIds(navAfter).contains(30210L));
        assertTrue(permissionChecker.has("sys:audit:export"));
    }

    @Test
    void singleMenuModuleAndEmptyDirectoryPruningShouldWorkForBothNavAndPermAggregation() {
        loginAsSuperAdmin();
        when(menuMapper.selectList(any())).thenReturn(sampleMenus);

        // 单菜单控：未授权 MOD_OPENAPI，但保留 30100 目录和 30110 用户管理；
        // 策略中心 30300 的唯一子菜单 30310 未授权，空目录 30300 应被自动裁掉。
        List<MenuTreeVO> nav = menuService.buildUserNavMenuTree(10001L, true);
        Set<Long> navIds = flattenMenuIds(nav);
        assertTrue(navIds.contains(30100L));
        assertTrue(navIds.contains(30110L));
        assertFalse(navIds.contains(30150L));
        assertFalse(navIds.contains(30300L));
        assertFalse(navIds.contains(30310L));

        List<PermTreeVO> permTree = rolePermService.listFullPermTree();
        Set<Long> permIds = flattenPermIds(permTree);
        assertTrue(permIds.contains(30100L));
        assertTrue(permIds.contains(30110L));
        assertFalse(permIds.contains(30150L));
        assertFalse(permIds.contains(30151L));
        assertFalse(permIds.contains(30300L));

        // 登录权限码聚合也必须过滤掉未授权模块
        SysRole opsRole = new SysRole();
        opsRole.setId(20010L);
        opsRole.setRoleCode("ops_role");
        opsRole.setStatusFlag(1);
        opsRole.setDataScope(DataScopeHelper.SCOPE_ALL);
        when(userRoleMapper.selectList(any())).thenReturn(List.of(new SysUserRole(500L, 20010L, null)));
        when(roleMapper.selectList(any())).thenReturn(List.of(opsRole));
        when(roleMenuMapper.selectList(any())).thenReturn(List.of(
                new SysRoleMenu(20010L, 30110L, null),
                new SysRoleMenu(20010L, 30150L, null),
                new SysRoleMenu(20010L, 30151L, null),
                new SysRoleMenu(20010L, 30211L, null)
        ));
        var bundle = rolePermService.loadRoleAndPermCodesByUserId(500L, 100L);
        assertEquals(Set.of("sys:user:view"), bundle.permCodes());
    }

    @Test
    void saveMenuShouldRejectCreatePreserveLicenseModuleAndBlockUnlicensedEdit() {
        loginAsSuperAdmin();

        // 1. 受控运维模式下禁止新增菜单（id == null）
        MenuSaveDTO createDto = new MenuSaveDTO();
        createDto.setMenuName("测试菜单");
        BizException createEx = assertThrows(BizException.class, () -> menuService.saveMenu(createDto));
        assertTrue(createEx.getMessage().contains("仅支持编辑已有菜单"));

        // 2. grantRolePerms 拒绝授予未授权模块菜单
        SysRole customRole = new SysRole();
        customRole.setId(20020L);
        customRole.setRoleCode("custom_role");
        customRole.setRoleName("自定义角色");
        customRole.setBuiltinFlag(0);
        customRole.setStatusFlag(1);
        customRole.setDataScope(DataScopeHelper.SCOPE_ALL);
        when(roleMapper.selectById(20020L)).thenReturn(customRole);
        RoleGrantPermDTO grantDto = new RoleGrantPermDTO();
        grantDto.setRoleId(20020L);
        grantDto.setPermIds(List.of(30151L));
        doReturn(List.of(menu(30151L, 30150L, "创建凭证", 3, "sys:openapp:create", null)))
                .doReturn(sampleMenus)
                .when(menuMapper).selectList(any());
        BizException grantEx = assertThrows(BizException.class, () -> rolePermService.grantRolePerms(grantDto));
        assertTrue(grantEx.getMessage().contains("未授权的功能模块"));

        // 3. 即使超管也不允许编辑未授权模块菜单（30200 所属 MOD_AUDIT 未授权）
        doReturn(sampleMenus).when(menuMapper).selectList(any());
        when(menuMapper.selectById(30200L)).thenReturn(sampleMenus.get(4));
        MenuSaveDTO unlicensedEdit = new MenuSaveDTO();
        unlicensedEdit.setId(30200L);
        unlicensedEdit.setMenuName("篡改审计中心");
        BizException unlicensedEx = assertThrows(BizException.class, () -> menuService.saveMenu(unlicensedEdit));
        assertTrue(unlicensedEx.getMessage().contains("未包含目标菜单所属功能模块"));

        // 4. 编辑已授权菜单（30150）后，licenseModule 必须保持原值 "MOD_OPENAPI" 且技术字段不变
        allowedModules.add("MOD_OPENAPI");
        SysMenu existingOpenApp = sampleMenus.get(2);
        existingOpenApp.setRoutePath("/system/open-app");
        existingOpenApp.setComponentPath("system/openapp/OpenAppManageView");
        when(menuMapper.selectById(30150L)).thenReturn(existingOpenApp);

        MenuSaveDTO updateDto = new MenuSaveDTO();
        updateDto.setId(30150L);
        updateDto.setMenuName("第三方凭证管理");
        updateDto.setSortOrder(8);
        updateDto.setStatusFlag(1);
        updateDto.setVisibleFlag(1);
        menuService.saveMenu(updateDto);

        assertEquals("第三方凭证管理", existingOpenApp.getMenuName());
        assertEquals("MOD_OPENAPI", existingOpenApp.getLicenseModule());
        assertEquals(30100L, existingOpenApp.getParentId());
        assertEquals(2, existingOpenApp.getMenuType());
        assertEquals("sys:openapp:view", existingOpenApp.getPermCode());
        assertEquals("/system/open-app", existingOpenApp.getRoutePath());
        assertEquals("system/openapp/OpenAppManageView", existingOpenApp.getComponentPath());
        assertTrue(permissionChecker.has("sys:openapp:create"));
    }

    private void loginAsSuperAdmin() {
        LoginUser admin = new LoginUser();
        admin.setUserId(10001L);
        admin.setUserAccount("admin");
        admin.setRoleCodes(Set.of(LoginUser.SUPER_ADMIN_ROLE));
        admin.setPermCodes(Set.of(LoginUser.ALL_PERMISSION_WILDCARD));
        admin.setDataScopeAll(true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin, null, Collections.emptyList()));
    }

    private static SysMenu menu(
            Long id, Long parentId, String name, int type, String permCode, String licenseModule) {
        SysMenu m = new SysMenu();
        m.setId(id);
        m.setParentId(parentId);
        m.setMenuName(name);
        m.setMenuType(type);
        m.setPermCode(permCode);
        m.setLicenseModule(licenseModule);
        m.setStatusFlag(1);
        m.setVisibleFlag(1);
        m.setSortOrder(1);
        return m;
    }

    private static Set<Long> flattenMenuIds(List<MenuTreeVO> nodes) {
        return nodes.stream().flatMap(n -> {
            Set<Long> ids = new HashSet<>();
            ids.add(n.getId());
            if (n.getChildren() != null && !n.getChildren().isEmpty()) {
                ids.addAll(flattenMenuIds(n.getChildren()));
            }
            return ids.stream();
        }).collect(Collectors.toSet());
    }

    private static Set<Long> flattenPermIds(List<PermTreeVO> nodes) {
        return nodes.stream().flatMap(n -> {
            Set<Long> ids = new HashSet<>();
            ids.add(n.getId());
            if (n.getChildren() != null && !n.getChildren().isEmpty()) {
                ids.addAll(flattenPermIds(n.getChildren()));
            }
            return ids.stream();
        }).collect(Collectors.toSet());
    }
}
