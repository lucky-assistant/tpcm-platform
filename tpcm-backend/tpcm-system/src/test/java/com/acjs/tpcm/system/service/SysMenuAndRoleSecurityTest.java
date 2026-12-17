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

    private LoginUser loginAs(Set<String> roles, Set<String> perms, boolean dataScopeAll, Set<Long> deptIds, Long ownDeptId) {
        LoginUser lu = new LoginUser();
        lu.setUserId(200L);
        lu.setDeptId(ownDeptId);
        lu.setUserAccount("ops_user");
        lu.setRoleCodes(roles);
        lu.setPermCodes(perms);
        lu.setDataScopeAll(dataScopeAll);
        lu.setDataScopeDeptIds(deptIds);
        lu.setDataScopeSelfOnly(deptIds.isEmpty() && !dataScopeAll);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(lu, null, Collections.emptyList()));
        return lu;
    }

    @Test
    void shouldBlockWildcardAndUnownedPermCodeInSaveMenu() {
        loginAs(Set.of("ops_manager"), Set.of("sys:menu:update"), false, Set.of(101L), 101L);

        MenuSaveDTO wildcardDto = new MenuSaveDTO();
        wildcardDto.setMenuName("提权按钮");
        wildcardDto.setMenuType(3);
        wildcardDto.setPermCode("*:*:*");
        BizException ex1 = assertThrows(BizException.class, () -> menuService.saveMenu(wildcardDto));
        assertTrue(ex1.getMessage().contains("*:*:*"));

        MenuSaveDTO unownedDto = new MenuSaveDTO();
        unownedDto.setMenuName("未拥有按钮");
        unownedDto.setMenuType(3);
        unownedDto.setPermCode("sys:config:update");
        BizException ex2 = assertThrows(BizException.class, () -> menuService.saveMenu(unownedDto));
        assertTrue(ex2.getMessage().contains("未拥有的权限标识"));
        verify(menuMapper, never()).insert(any(SysMenu.class));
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
    void shouldBlockDeletingOrDisablingUnownedMenuPermission() {
        loginAs(Set.of("ops_manager"), Set.of("sys:menu:update", "sys:menu:delete"), false, Set.of(101L), 101L);

        SysMenu highMenu = new SysMenu();
        highMenu.setId(9001L);
        highMenu.setParentId(0L);
        highMenu.setMenuName("系统参数编辑");
        highMenu.setMenuType(3);
        highMenu.setPermCode("sys:config:update");
        highMenu.setStatusFlag(1);
        when(menuMapper.selectById(9001L)).thenReturn(highMenu);

        // 1. 删除未拥有权限节点 -> 拒绝
        BizException delEx = assertThrows(BizException.class, () -> menuService.deleteMenu(9001L));
        assertTrue(delEx.getMessage().contains("未拥有的权限节点"));
        verify(menuMapper, never()).deleteById(9001L);

        // 2. 不改 permCode 仅停用未拥有权限节点 -> 拒绝
        MenuSaveDTO disableDto = new MenuSaveDTO();
        disableDto.setId(9001L);
        disableDto.setMenuName("系统参数编辑");
        disableDto.setMenuType(3);
        disableDto.setPermCode("sys:config:update");
        disableDto.setStatusFlag(0);
        BizException disableEx = assertThrows(BizException.class, () -> menuService.saveMenu(disableDto));
        assertTrue(disableEx.getMessage().contains("未拥有的权限"));

        // 3. 试图清空未拥有权限节点的 permCode 并停用 -> 仍须拒绝
        disableDto.setPermCode(null);
        BizException clearEx = assertThrows(BizException.class, () -> menuService.saveMenu(disableDto));
        assertTrue(clearEx.getMessage().contains("未拥有的权限节点"));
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
        disableDirDto.setParentId(0L);
        disableDirDto.setMenuName("系统管理目录");
        disableDirDto.setMenuType(1);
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

        // 2. 安全保密员（sec_admin）可向自定义角色授予非审计权限，但禁止授予安全审计权限
        loginAs(Set.of(LoginUser.SEC_ADMIN_ROLE), Set.of("sys:role:grant", "sys:role:view"), true, Collections.emptySet(), 100L);
        SysRole customRole = new SysRole();
        customRole.setId(30010L);
        customRole.setRoleCode("biz_operator");
        customRole.setRoleName("业务操作员");
        customRole.setBuiltinFlag(0);
        customRole.setDataScope(DataScopeHelper.SCOPE_ALL);
        when(roleMapper.selectById(30010L)).thenReturn(customRole);
        when(roleMenuMapper.selectList(any())).thenReturn(Collections.emptyList());

        SysMenu auditMenu = new SysMenu();
        auditMenu.setId(30210L);
        auditMenu.setPermCode("sys:audit:view");
        when(menuMapper.selectList(any())).thenReturn(List.of(auditMenu));

        RoleGrantPermDTO grantAudit = new RoleGrantPermDTO();
        grantAudit.setRoleId(30010L);
        grantAudit.setPermIds(List.of(30210L));
        BizException auditEx = assertThrows(BizException.class, () -> rolePermService.grantRolePerms(grantAudit));
        assertTrue(auditEx.getMessage().contains("安全审计权限"));

        SysMenu deptMenu = new SysMenu();
        deptMenu.setId(30105L);
        deptMenu.setPermCode("sys:dept:view");
        when(menuMapper.selectList(any())).thenReturn(List.of(deptMenu));

        RoleGrantPermDTO grantBiz = new RoleGrantPermDTO();
        grantBiz.setRoleId(30010L);
        grantBiz.setPermIds(List.of(30105L));
        assertDoesNotThrow(() -> rolePermService.grantRolePerms(grantBiz));
    }

    @Test
    void shouldDistinguishBuiltinRoleEditingVsUserRoleAssignment() {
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

        // 1. sec_admin 不可修改内置角色菜单，但可将非 super_admin 的内置角色分配给用户
        LoginUser secOp = loginAs(Set.of(LoginUser.SEC_ADMIN_ROLE), Set.of("sys:user:assign-role"), true, Collections.emptySet(), 100L);
        BizException editBuiltinEx = assertThrows(BizException.class,
                () -> rolePermService.assertRoleWithinOperatorAuthority(sysAdminRole, secOp));
        assertTrue(editBuiltinEx.getMessage().contains("不允许修改系统内置角色"));
        assertDoesNotThrow(() -> rolePermService.assertRoleAssignableToUser(sysAdminRole, secOp));

        BizException assignSuperEx = assertThrows(BizException.class,
                () -> rolePermService.assertRoleAssignableToUser(superAdminRole, secOp));
        assertTrue(assignSuperEx.getMessage().contains("仅系统内置超级管理员"));

        // 2. 常规/自定义超管（非内置 admin）可调整内置三员角色，但仍不可分配 super_admin
        LoginUser regularSuper = loginAs(Set.of(LoginUser.SUPER_ADMIN_ROLE), Set.of(LoginUser.ALL_PERMISSION_WILDCARD), true, Collections.emptySet(), 100L);
        assertDoesNotThrow(() -> rolePermService.assertRoleWithinOperatorAuthority(sysAdminRole, regularSuper));
        assertDoesNotThrow(() -> rolePermService.assertRoleAssignableToUser(sysAdminRole, regularSuper));
        assertThrows(BizException.class, () -> rolePermService.assertRoleAssignableToUser(superAdminRole, regularSuper));
    }
}
