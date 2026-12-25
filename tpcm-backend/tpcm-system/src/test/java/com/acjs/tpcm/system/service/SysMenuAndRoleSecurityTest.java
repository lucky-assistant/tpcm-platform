package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.framework.security.manager.DataScopeHelper;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.system.domain.dto.MenuSaveDTO;
import com.acjs.tpcm.system.domain.dto.RoleGrantPermDTO;
import com.acjs.tpcm.system.domain.dto.RoleSaveDTO;
import com.acjs.tpcm.system.domain.entity.SysMenu;
import com.acjs.tpcm.system.domain.entity.SysRole;
import com.acjs.tpcm.system.domain.entity.SysRoleDept;
import com.acjs.tpcm.system.domain.entity.SysRoleMenu;
import com.acjs.tpcm.system.domain.entity.SysUserRole;
import com.acjs.tpcm.system.mapper.SysMenuMapper;
import com.acjs.tpcm.system.mapper.SysRoleDeptMapper;
import com.acjs.tpcm.system.mapper.SysRoleMapper;
import com.acjs.tpcm.system.mapper.SysRoleMenuMapper;
import com.acjs.tpcm.system.mapper.SysUserRoleMapper;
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
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 菜单与角色防越权安全回归测试（拦截 *:*:* 提权、自定义高权角色权限超集越权、数据范围扩张越权）
 */
@ExtendWith(MockitoExtension.class)
class SysMenuAndRoleSecurityTest {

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

    private SysMenuService menuService;
    private SysRolePermService rolePermService;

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
        menuService = new SysMenuService(menuMapper, roleMenuMapper, userRoleMapper, roleMapper, tokenSessionManager);
        rolePermService = new SysRolePermService(
                roleMapper, menuMapper, roleMenuMapper, roleDeptMapper, userRoleMapper, deptService, tokenSessionManager);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private LoginUser loginAs(
            String account,
            Set<String> roles,
            Set<String> perms,
            boolean dataScopeAll,
            Set<Long> deptIds,
            Long ownDeptId) {
        LoginUser lu = new LoginUser();
        lu.setUserId(200L);
        lu.setDeptId(ownDeptId);
        lu.setUserAccount(account);
        lu.setRoleCodes(roles);
        lu.setPermCodes(perms);
        lu.setDataScopeAll(dataScopeAll);
        lu.setDataScopeDeptIds(deptIds);
        lu.setDataScopeSelfOnly(deptIds.isEmpty() && !dataScopeAll);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(lu, null, Collections.emptyList()));
        return lu;
    }

    private LoginUser loginAs(Set<String> roles, Set<String> perms, boolean dataScopeAll, Set<Long> deptIds, Long ownDeptId) {
        return loginAs("ops_user", roles, perms, dataScopeAll, deptIds, ownDeptId);
    }

    @Test
    void shouldRejectMenuCreationAndPreserveImmutableTechnicalFields() {
        loginAs(Set.of(LoginUser.SUPER_ADMIN_ROLE), Set.of(LoginUser.ALL_PERMISSION_WILDCARD), true, Collections.emptySet(), 100L);

        // 1. 受控运维模式下禁止新增菜单（id == null）
        MenuSaveDTO createDto = new MenuSaveDTO();
        createDto.setMenuName("非法新增菜单");
        BizException createEx = assertThrows(BizException.class, () -> menuService.saveMenu(createDto));
        assertTrue(createEx.getMessage().contains("仅支持编辑已有菜单"));
        verify(menuMapper, never()).insert(any(SysMenu.class));

        // 2. 编辑已有菜单仅更新安全展示与启停字段，绝不篡改技术关键字段与 licenseModule
        SysMenu existing = new SysMenu();
        existing.setId(30150L);
        existing.setParentId(30100L);
        existing.setMenuName("第三方应用凭证");
        existing.setMenuType(2);
        existing.setPermCode("sys:openapp:view");
        existing.setRoutePath("/system/open-app");
        existing.setComponentPath("system/openapp/OpenAppManageView");
        existing.setLicenseModule("MOD_OPENAPI");
        existing.setIconName("Connection");
        existing.setVisibleFlag(1);
        existing.setSortOrder(7);
        existing.setStatusFlag(1);
        when(menuMapper.selectById(30150L)).thenReturn(existing);

        MenuSaveDTO editDto = new MenuSaveDTO();
        editDto.setId(30150L);
        editDto.setMenuName("开放凭证");
        editDto.setIconName("Key");
        editDto.setSortOrder(15);
        editDto.setStatusFlag(1);
        editDto.setRemarkText("展示名调整");
        menuService.saveMenu(editDto);

        assertEquals("开放凭证", existing.getMenuName());
        assertEquals("Key", existing.getIconName());
        assertEquals(1, existing.getVisibleFlag());
        assertEquals(15, existing.getSortOrder());
        assertEquals("展示名调整", existing.getRemarkText());
        // 不可变元数据保持原值
        assertEquals(30100L, existing.getParentId());
        assertEquals(2, existing.getMenuType());
        assertEquals("sys:openapp:view", existing.getPermCode());
        assertEquals("/system/open-app", existing.getRoutePath());
        assertEquals("system/openapp/OpenAppManageView", existing.getComponentPath());
        assertEquals("MOD_OPENAPI", existing.getLicenseModule());
        verify(menuMapper).updateById(existing);
    }

    @Test
    void shouldBlockDisablingDirectoryAndMenuManageSelfLockEntries() {
        loginAs(Set.of(LoginUser.SUPER_ADMIN_ROLE), Set.of(LoginUser.ALL_PERMISSION_WILDCARD), true, Collections.emptySet(), 100L);

        // 1. 禁止停用一级目录
        SysMenu rootDir = new SysMenu();
        rootDir.setId(30200L);
        rootDir.setParentId(0L);
        rootDir.setMenuName("安全审计中心");
        rootDir.setMenuType(1);
        rootDir.setPermCode("sys:dir:audit");
        rootDir.setStatusFlag(1);
        when(menuMapper.selectById(30200L)).thenReturn(rootDir);

        MenuSaveDTO disableDir = new MenuSaveDTO();
        disableDir.setId(30200L);
        disableDir.setMenuName("安全审计中心");
        disableDir.setStatusFlag(0);
        BizException dirEx = assertThrows(BizException.class, () -> menuService.saveMenu(disableDir));
        assertTrue(dirEx.getMessage().contains("一级目录"));

        // 2. 禁止停用菜单管理自身入口（sys:menu:view / sys:menu:update），防止自锁
        SysMenu menuPage = new SysMenu();
        menuPage.setId(30125L);
        menuPage.setParentId(30100L);
        menuPage.setMenuName("菜单与权限");
        menuPage.setMenuType(2);
        menuPage.setPermCode("sys:menu:view");
        menuPage.setStatusFlag(1);
        when(menuMapper.selectById(30125L)).thenReturn(menuPage);

        MenuSaveDTO disableMenuPage = new MenuSaveDTO();
        disableMenuPage.setId(30125L);
        disableMenuPage.setMenuName("菜单与权限");
        disableMenuPage.setStatusFlag(0);
        BizException pageEx = assertThrows(BizException.class, () -> menuService.saveMenu(disableMenuPage));
        assertTrue(pageEx.getMessage().contains("不允许停用"));

        SysMenu menuEditBtn = new SysMenu();
        menuEditBtn.setId(30127L);
        menuEditBtn.setParentId(30125L);
        menuEditBtn.setMenuName("编辑菜单");
        menuEditBtn.setMenuType(3);
        menuEditBtn.setPermCode("sys:menu:update");
        menuEditBtn.setStatusFlag(1);
        when(menuMapper.selectById(30127L)).thenReturn(menuEditBtn);

        MenuSaveDTO disableMenuBtn = new MenuSaveDTO();
        disableMenuBtn.setId(30127L);
        disableMenuBtn.setMenuName("编辑菜单");
        disableMenuBtn.setStatusFlag(0);
        BizException btnEx = assertThrows(BizException.class, () -> menuService.saveMenu(disableMenuBtn));
        assertTrue(btnEx.getMessage().contains("不允许停用"));

        verify(menuMapper, never()).updateById(any(SysMenu.class));
    }

    @Test
    void shouldBlockCustomRolePrivilegeEscalationAndScopeExpansion() {
        LoginUser op = loginAs(Set.of("ops_manager"), Set.of("sys:user:view", "sys:role:create"), false, Collections.emptySet(), 101L);

        // 1. 仅本人数据权限操作者试图创建“本部门及以下(3)”角色 -> 必须拒绝
        RoleSaveDTO scopeDto = new RoleSaveDTO();
        scopeDto.setRoleCode("Expanded_Role");
        scopeDto.setRoleName("越权范围角色");
        scopeDto.setDataScope(DataScopeHelper.SCOPE_DEPT_AND_CHILD);
        BizException scopeEx = assertThrows(BizException.class, () -> rolePermService.saveRole(scopeDto));
        assertTrue(scopeEx.getMessage().contains("本部门及以下"));

        // 2. 自定义角色包含操作者未拥有的功能权限 -> 校验必须拒绝
        SysRole customHighRole = new SysRole();
        customHighRole.setId(30001L);
        customHighRole.setRoleCode("custom_high");
        customHighRole.setRoleName("自定义高权角色");
        customHighRole.setBuiltinFlag(0);
        customHighRole.setDataScope(DataScopeHelper.SCOPE_SELF_ONLY);

        SysRoleMenu rm = new SysRoleMenu();
        rm.setRoleId(30001L);
        rm.setMenuId(5001L);
        when(roleMenuMapper.selectList(any())).thenReturn(List.of(rm));

        SysMenu highMenu = new SysMenu();
        highMenu.setId(5001L);
        highMenu.setPermCode("sys:openapp:create");
        when(menuMapper.selectList(any())).thenReturn(List.of(highMenu));

        BizException permEx = assertThrows(BizException.class,
                () -> rolePermService.assertRoleWithinOperatorAuthority(customHighRole, op));
        assertTrue(permEx.getMessage().contains("sys:openapp:create"));
    }

    @Test
    void shouldBlockDisablingUnownedMenuPermission() {
        loginAs(Set.of("ops_manager"), Set.of("sys:menu:update"), false, Set.of(101L), 101L);

        SysMenu highMenu = new SysMenu();
        highMenu.setId(9001L);
        highMenu.setParentId(0L);
        highMenu.setMenuName("系统参数编辑");
        highMenu.setMenuType(3);
        highMenu.setPermCode("sys:config:update");
        highMenu.setStatusFlag(1);
        when(menuMapper.selectById(9001L)).thenReturn(highMenu);

        MenuSaveDTO disableDto = new MenuSaveDTO();
        disableDto.setId(9001L);
        disableDto.setMenuName("系统参数编辑");
        disableDto.setStatusFlag(0);
        BizException disableEx = assertThrows(BizException.class, () -> menuService.saveMenu(disableDto));
        assertTrue(disableEx.getMessage().contains("未拥有的权限节点"));
        verify(menuMapper, never()).updateById(any(SysMenu.class));
    }

    @Test
    void shouldBlockDisablingParentDirectoryContainingUnownedChildPermission() {
        loginAs(Set.of("ops_manager"), Set.of("sys:menu:update"), false, Set.of(101L), 101L);

        SysMenu parentDir = new SysMenu();
        parentDir.setId(8000L);
        parentDir.setParentId(0L);
        parentDir.setMenuName("系统管理目录");
        parentDir.setMenuType(1);
        parentDir.setPermCode(null);
        parentDir.setStatusFlag(1);

        SysMenu childBtn = new SysMenu();
        childBtn.setId(8001L);
        childBtn.setParentId(8000L);
        childBtn.setMenuName("OpenAPI凭证删除");
        childBtn.setMenuType(3);
        childBtn.setPermCode("sys:openapp:delete");
        childBtn.setStatusFlag(1);

        when(menuMapper.selectById(8000L)).thenReturn(parentDir);
        when(menuMapper.selectList(any())).thenReturn(List.of(parentDir, childBtn));

        MenuSaveDTO disableDirDto = new MenuSaveDTO();
        disableDirDto.setId(8000L);
        disableDirDto.setMenuName("系统管理目录");
        disableDirDto.setStatusFlag(0);

        BizException ex = assertThrows(BizException.class, () -> menuService.saveMenu(disableDirDto));
        assertTrue(ex.getMessage().contains("sys:openapp:delete"));
        verify(menuMapper, never()).updateById(any(SysMenu.class));
    }

    @Test
    void shouldAllowNullDeptCustomManagerToManageDeptRoleWithinClosedSubtree() {
        LoginUser hqManager = loginAs(Set.of("regional_admin"), Set.of("sys:role:update"), false, Set.of(200L, 201L), null);

        SysRole deptRole = new SysRole();
        deptRole.setId(30002L);
        deptRole.setRoleCode("branch_leader");
        deptRole.setRoleName("分部负责人");
        deptRole.setBuiltinFlag(0);
        deptRole.setDataScope(DataScopeHelper.SCOPE_DEPT_AND_CHILD);

        when(roleMenuMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(deptService.listDeptAndDescendantIds(200L)).thenReturn(Set.of(200L, 201L));
        when(deptService.listDeptAndDescendantIds(201L)).thenReturn(Set.of(201L));

        assertDoesNotThrow(() -> rolePermService.assertRoleWithinOperatorAuthority(deptRole, hqManager));
    }

    @Test
    void shouldRejectDuplicateRoleNameIgnoringCase() {
        loginAs(Set.of(LoginUser.SUPER_ADMIN_ROLE), Set.of(LoginUser.ALL_PERMISSION_WILDCARD), true, Collections.emptySet(), 100L);

        SysRole existing = new SysRole();
        existing.setId(20005L);
        existing.setRoleCode("ops_team");
        existing.setRoleName("Ops运维管理员");
        when(roleMapper.selectOne(any())).thenReturn(null);
        when(roleMapper.selectList(any())).thenReturn(List.of(existing));

        RoleSaveDTO dupDto = new RoleSaveDTO();
        dupDto.setRoleCode("ops_team_2");
        dupDto.setRoleName("ops运维管理员");
        dupDto.setDataScope(DataScopeHelper.SCOPE_SELF_ONLY);

        BizException ex = assertThrows(BizException.class, () -> rolePermService.saveRole(dupDto));
        assertTrue(ex.getMessage().contains("角色名称 [ops运维管理员] 已存在"));
        verify(roleMapper, never()).insert(any(SysRole.class));
    }

    @Test
    void shouldBlockDisablingBuiltinRoleAndEnforceSecAdminGrantBoundary() {
        // 1. 内置三员角色禁止停用（即使超管操作）
        loginAs(Set.of(LoginUser.SUPER_ADMIN_ROLE), Set.of(LoginUser.ALL_PERMISSION_WILDCARD), true, Collections.emptySet(), 100L);
        SysRole sysAdminRole = new SysRole();
        sysAdminRole.setId(20002L);
        sysAdminRole.setRoleCode(LoginUser.SYS_ADMIN_ROLE);
        sysAdminRole.setRoleName("系统管理员");
        sysAdminRole.setBuiltinFlag(1);
        sysAdminRole.setStatusFlag(1);
        sysAdminRole.setDataScope(DataScopeHelper.SCOPE_ALL);
        when(roleMapper.selectById(20002L)).thenReturn(sysAdminRole);
        when(roleMapper.selectOne(any())).thenReturn(sysAdminRole);
        when(roleMapper.selectList(any())).thenReturn(List.of(sysAdminRole));

        RoleSaveDTO disableBuiltin = new RoleSaveDTO();
        disableBuiltin.setId(20002L);
        disableBuiltin.setRoleCode(LoginUser.SYS_ADMIN_ROLE);
        disableBuiltin.setRoleName("系统管理员");
        disableBuiltin.setDataScope(DataScopeHelper.SCOPE_ALL);
        disableBuiltin.setStatusFlag(0);
        BizException disEx = assertThrows(BizException.class, () -> rolePermService.saveRole(disableBuiltin));
        assertTrue(disEx.getMessage().contains("不允许停用"));

        // 2. 专职授权官（sec_admin）可向自身 dataScope 内的自定义角色分配全量菜单，但严禁越出自身 dataScope；
        //    其他普通自定义管理员（非 sec_admin）仍严格受限于自身当前 permCodes 子集
        loginAs(Set.of(LoginUser.SEC_ADMIN_ROLE),
                Set.of("sys:role:grant", "sys:role:view"),
                true, Collections.emptySet(), 100L);
        SysRole customRole = new SysRole();
        customRole.setId(30010L);
        customRole.setRoleCode("biz_operator");
        customRole.setRoleName("业务操作员");
        customRole.setBuiltinFlag(0);
        customRole.setDataScope(DataScopeHelper.SCOPE_ALL);
        when(roleMapper.selectById(30010L)).thenReturn(customRole);

        SysMenu auditMenu = new SysMenu();
        auditMenu.setId(30210L);
        auditMenu.setPermCode("sys:audit:view");
        SysMenu deptMenu = new SysMenu();
        deptMenu.setId(30105L);
        deptMenu.setPermCode("sys:dept:view");
        when(menuMapper.selectList(any())).thenReturn(List.of(auditMenu, deptMenu));

        RoleGrantPermDTO secGrantAll = new RoleGrantPermDTO();
        secGrantAll.setRoleId(30010L);
        secGrantAll.setPermIds(List.of(30210L, 30105L));
        assertDoesNotThrow(() -> rolePermService.grantRolePerms(secGrantAll));

        // 2.1 若 sec_admin 自身 dataScope 收窄为仅某部门，则仍禁止操作全量数据权限角色
        loginAs("scoped_sec", Set.of(LoginUser.SEC_ADMIN_ROLE),
                Set.of("sys:role:grant", "sys:role:view"),
                false, Set.of(101L), 101L);
        BizException secScopeEx = assertThrows(BizException.class, () -> rolePermService.grantRolePerms(secGrantAll));
        assertTrue(secScopeEx.getMessage().contains("全部数据权限"));

        // 2.2 非 sec_admin 的普通自定义管理员严格按自身当前 permCodes 子集收敛，禁止授出未拥有的菜单权限
        loginAs("normal_mgr", Set.of("ops_manager"),
                Set.of("sys:role:grant", "sys:role:view", "sys:user:view"),
                true, Collections.emptySet(), 100L);
        when(roleMenuMapper.selectList(any())).thenReturn(Collections.emptyList());
        when(menuMapper.selectList(any())).thenReturn(List.of(deptMenu));

        RoleGrantPermDTO normalGrantUnowned = new RoleGrantPermDTO();
        normalGrantUnowned.setRoleId(30010L);
        normalGrantUnowned.setPermIds(List.of(30105L));
        BizException unownedEx = assertThrows(BizException.class, () -> rolePermService.grantRolePerms(normalGrantUnowned));
        assertTrue(unownedEx.getMessage().contains("sys:dept:view"));

        SysMenu ownedUserMenu = new SysMenu();
        ownedUserMenu.setId(30110L);
        ownedUserMenu.setPermCode("sys:user:view");
        when(menuMapper.selectList(any())).thenReturn(List.of(ownedUserMenu));

        RoleGrantPermDTO normalGrantOwned = new RoleGrantPermDTO();
        normalGrantOwned.setRoleId(30010L);
        normalGrantOwned.setPermIds(List.of(30110L));
        assertDoesNotThrow(() -> rolePermService.grantRolePerms(normalGrantOwned));

        // 2.3 自定义角色完整授予与 sec_admin 同等的核心授权权限后，享有同等全菜单授出能力（仍严格受限于自身 dataScope）
        loginAs("branch_sec", Set.of("branch_sec_admin"),
                LoginUser.SECURITY_GRANT_CORE_PERMS,
                false, Set.of(101L), 101L);
        SysRole branchCustomRole = new SysRole();
        branchCustomRole.setId(30011L);
        branchCustomRole.setRoleCode("branch_biz");
        branchCustomRole.setRoleName("分部业务员");
        branchCustomRole.setBuiltinFlag(0);
        branchCustomRole.setDataScope(DataScopeHelper.SCOPE_DEPT_ONLY);
        when(roleMapper.selectById(30011L)).thenReturn(branchCustomRole);
        when(menuMapper.selectList(any())).thenReturn(List.of(auditMenu, deptMenu));

        RoleGrantPermDTO branchGrantAll = new RoleGrantPermDTO();
        branchGrantAll.setRoleId(30011L);
        branchGrantAll.setPermIds(List.of(30210L, 30105L));
        assertDoesNotThrow(() -> rolePermService.grantRolePerms(branchGrantAll));

        // 分部自定义授权官依然不能越出自身 dataScope 操作全量数据权限角色
        BizException branchScopeEx = assertThrows(BizException.class, () -> rolePermService.grantRolePerms(secGrantAll));
        assertTrue(branchScopeEx.getMessage().contains("全部数据权限"));
    }

    @Test
    void shouldDistinguishGenesisCustomSuperSecAdminAndNormalAdminRoleAuthority() {
        SysRole sysAdminRole = new SysRole();
        sysAdminRole.setId(20002L);
        sysAdminRole.setRoleCode(LoginUser.SYS_ADMIN_ROLE);
        sysAdminRole.setRoleName("系统管理员");
        sysAdminRole.setBuiltinFlag(1);
        sysAdminRole.setDataScope(DataScopeHelper.SCOPE_ALL);

        SysRole superAdminRole = new SysRole();
        superAdminRole.setId(20001L);
        superAdminRole.setRoleCode(LoginUser.SUPER_ADMIN_ROLE);
        superAdminRole.setRoleName("超级管理员");
        superAdminRole.setBuiltinFlag(1);
        superAdminRole.setDataScope(DataScopeHelper.SCOPE_ALL);

        // 1. 专职授权官（sec_admin）不可修改内置角色，不可分配 super_admin，但在自身 dataScope 内可分配非超管角色
        LoginUser secOp = loginAs(Set.of(LoginUser.SEC_ADMIN_ROLE), Set.of("sys:user:assign-role"), true, Collections.emptySet(), 100L);
        BizException editBuiltinEx = assertThrows(BizException.class,
                () -> rolePermService.assertRoleWithinOperatorAuthority(sysAdminRole, secOp));
        assertTrue(editBuiltinEx.getMessage().contains("不允许修改系统内置角色"));
        assertDoesNotThrow(() -> rolePermService.assertRoleAssignableToUser(sysAdminRole, secOp));

        BizException assignSuperEx = assertThrows(BizException.class,
                () -> rolePermService.assertRoleAssignableToUser(superAdminRole, secOp));
        assertTrue(assignSuperEx.getMessage().contains("创世超级管理员"));

        // 2. 其他普通自定义管理员（非 sec_admin）不可分配含自身未拥有权限的角色
        LoginUser normalOp = loginAs("normal_mgr", Set.of("ops_manager"), Set.of("sys:user:assign-role"), true, Collections.emptySet(), 100L);
        SysRoleMenu sysMenuBind = new SysRoleMenu();
        sysMenuBind.setRoleId(20002L);
        sysMenuBind.setMenuId(30172L);
        when(roleMenuMapper.selectList(any())).thenReturn(List.of(sysMenuBind));
        SysMenu upgradeMenu = new SysMenu();
        upgradeMenu.setId(30172L);
        upgradeMenu.setPermCode("sys:upgrade:exec");
        when(menuMapper.selectList(any())).thenReturn(List.of(upgradeMenu));

        BizException assignHigherEx = assertThrows(BizException.class,
                () -> rolePermService.assertRoleAssignableToUser(sysAdminRole, normalOp));
        assertTrue(assignHigherEx.getMessage().contains("sys:upgrade:exec"));

        // 3. L1 自定义超管可调整非 super_admin 的内置角色与分配普通角色，但严禁修改或分配 super_admin
        LoginUser customSuper = loginAs("custom_super", Set.of(LoginUser.SUPER_ADMIN_ROLE),
                Set.of(LoginUser.ALL_PERMISSION_WILDCARD), true, Collections.emptySet(), 100L);
        assertDoesNotThrow(() -> rolePermService.assertRoleWithinOperatorAuthority(sysAdminRole, customSuper));
        assertDoesNotThrow(() -> rolePermService.assertRoleAssignableToUser(sysAdminRole, customSuper));
        assertThrows(BizException.class, () -> rolePermService.assertRoleWithinOperatorAuthority(superAdminRole, customSuper));
        assertThrows(BizException.class, () -> rolePermService.assertRoleAssignableToUser(superAdminRole, customSuper));

        // 4. L0 创世超管可对外分配 super_admin，但 super_admin 角色定义本身仍受不可变保护
        LoginUser genesisSuper = loginAs("admin", Set.of(LoginUser.SUPER_ADMIN_ROLE),
                Set.of(LoginUser.ALL_PERMISSION_WILDCARD), true, Collections.emptySet(), 100L);
        assertDoesNotThrow(() -> rolePermService.assertRoleAssignableToUser(superAdminRole, genesisSuper));
        assertThrows(BizException.class, () -> rolePermService.assertRoleWithinOperatorAuthority(superAdminRole, genesisSuper));
    }

    @Test
    void shouldBlockEditingSuperAdminRoleAndProbingSuperAdminPermsByNonSuperAdmin() {
        SysRole superRole = new SysRole();
        superRole.setId(20001L);
        superRole.setRoleCode(LoginUser.SUPER_ADMIN_ROLE);
        superRole.setRoleName("超级管理员");
        superRole.setBuiltinFlag(1);
        superRole.setStatusFlag(1);
        superRole.setDataScope(DataScopeHelper.SCOPE_ALL);
        when(roleMapper.selectById(20001L)).thenReturn(superRole);

        // 1. 即使 L1 自定义超管也不允许通过 updateRole 修改 super_admin 角色信息
        loginAs("custom_super", Set.of(LoginUser.SUPER_ADMIN_ROLE),
                Set.of(LoginUser.ALL_PERMISSION_WILDCARD), true, Collections.emptySet(), 100L);
        when(roleMapper.selectOne(any())).thenReturn(superRole);
        when(roleMapper.selectList(any())).thenReturn(List.of(superRole));

        RoleSaveDTO editSuperDto = new RoleSaveDTO();
        editSuperDto.setId(20001L);
        editSuperDto.setRoleCode(LoginUser.SUPER_ADMIN_ROLE);
        editSuperDto.setRoleName("被篡改的超管");
        editSuperDto.setDataScope(DataScopeHelper.SCOPE_ALL);
        editSuperDto.setStatusFlag(1);
        BizException editEx = assertThrows(BizException.class, () -> rolePermService.saveRole(editSuperDto));
        assertTrue(editEx.getMessage().contains("超级管理员角色受最高保护"));
        verify(roleMapper, never()).updateById(any(SysRole.class));

        // 2. 普通管理员不可越权探测 super_admin 角色的权限列表或部门列表（防 IDOR）
        loginAs("ops_user", Set.of("ops_manager"), Set.of("sys:role:view"), false, Set.of(101L), 101L);
        assertThrows(BizException.class, () -> rolePermService.listPermIdsByRoleId(20001L));
        assertThrows(BizException.class, () -> rolePermService.listDeptIdsByRoleId(20001L));
    }

    @Test
    void shouldBlockHidingSharedParentDirectoryAndEditingUnownedBlankPermMenu() {
        loginAs("ops_user", Set.of("ops_manager"),
                Set.of("sys:dir:manage", "sys:menu:view", "sys:menu:update"),
                false, Set.of(101L), 101L);

        // 1. 禁止隐藏（visibleFlag=0）包含未拥有子权限的共享父目录
        SysMenu sharedDir = new SysMenu();
        sharedDir.setId(30100L);
        sharedDir.setParentId(0L);
        sharedDir.setMenuName("系统核心管理");
        sharedDir.setMenuType(1);
        sharedDir.setPermCode("sys:dir:manage");
        sharedDir.setVisibleFlag(1);
        sharedDir.setStatusFlag(1);

        SysMenu unownedChild = new SysMenu();
        unownedChild.setId(30140L);
        unownedChild.setParentId(30100L);
        unownedChild.setMenuName("安全与系统参数");
        unownedChild.setMenuType(2);
        unownedChild.setPermCode("sys:config:view");

        when(menuMapper.selectById(30100L)).thenReturn(sharedDir);
        when(menuMapper.selectList(any())).thenReturn(List.of(sharedDir, unownedChild));

        MenuSaveDTO hideDirDto = new MenuSaveDTO();
        hideDirDto.setId(30100L);
        hideDirDto.setMenuName("系统核心管理");
        hideDirDto.setSortOrder(99);
        hideDirDto.setStatusFlag(1);
        BizException hideEx = assertThrows(BizException.class, () -> menuService.saveMenu(hideDirDto));
        assertTrue(hideEx.getMessage().contains("sys:config:view"));

        // 2. 禁止编辑无 permCode 但未授权给自己的菜单节点
        SysMenu unownedBlankPermPage = new SysMenu();
        unownedBlankPermPage.setId(99001L);
        unownedBlankPermPage.setParentId(0L);
        unownedBlankPermPage.setMenuName("隐藏业务页");
        unownedBlankPermPage.setMenuType(2);
        unownedBlankPermPage.setPermCode(null);
        when(menuMapper.selectById(99001L)).thenReturn(unownedBlankPermPage);
        when(userRoleMapper.selectList(any())).thenReturn(Collections.emptyList());

        MenuSaveDTO editBlankDto = new MenuSaveDTO();
        editBlankDto.setId(99001L);
        editBlankDto.setMenuName("篡改业务页");
        editBlankDto.setStatusFlag(0);
        BizException blankEditEx = assertThrows(BizException.class, () -> menuService.saveMenu(editBlankDto));
        assertTrue(blankEditEx.getMessage().contains("未获授权"));
        verify(menuMapper, never()).updateById(any(SysMenu.class));
    }
}
