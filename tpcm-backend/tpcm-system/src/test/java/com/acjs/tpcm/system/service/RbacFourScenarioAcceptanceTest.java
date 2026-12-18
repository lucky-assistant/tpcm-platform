package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.common.model.PageResult;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.security.manager.DataScopeHelper;
import com.acjs.tpcm.framework.security.manager.PermissionChecker;
import com.acjs.tpcm.framework.security.manager.ServerCryptoService;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.system.domain.dto.MenuSaveDTO;
import com.acjs.tpcm.system.domain.dto.RoleGrantPermDTO;
import com.acjs.tpcm.system.domain.dto.RoleSaveDTO;
import com.acjs.tpcm.system.domain.dto.UserQueryDTO;
import com.acjs.tpcm.system.domain.dto.UserResetPwdDTO;
import com.acjs.tpcm.system.domain.dto.UserSaveDTO;
import com.acjs.tpcm.system.domain.entity.SysDept;
import com.acjs.tpcm.system.domain.entity.SysMenu;
import com.acjs.tpcm.system.domain.entity.SysRole;
import com.acjs.tpcm.system.domain.entity.SysRoleDept;
import com.acjs.tpcm.system.domain.entity.SysRoleMenu;
import com.acjs.tpcm.system.domain.entity.SysUser;
import com.acjs.tpcm.system.domain.entity.SysUserRole;
import com.acjs.tpcm.system.domain.vo.MenuTreeVO;
import com.acjs.tpcm.system.domain.vo.PermTreeVO;
import com.acjs.tpcm.system.domain.vo.UserVO;
import com.acjs.tpcm.system.mapper.SysDeptMapper;
import com.acjs.tpcm.system.mapper.SysMenuMapper;
import com.acjs.tpcm.system.mapper.SysRoleDeptMapper;
import com.acjs.tpcm.system.mapper.SysRoleMapper;
import com.acjs.tpcm.system.mapper.SysRoleMenuMapper;
import com.acjs.tpcm.system.mapper.SysUserMapper;
import com.acjs.tpcm.system.mapper.SysUserRoleMapper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.io.Serializable;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * RBAC 四大联调验收场景端到端联动测试。
 * <p>
 * 真实串联 {@link SysDeptService}、{@link SysMenuService}、{@link SysRolePermService}、{@link SysUserService}、
 * {@link PermissionChecker} 与 {@link DataScopeHelper}，在有状态内存数据集上完整回放：
 * <ul>
 *   <li>场景 1：L0 创世超管（admin）创建自定义超管、专职授权官与普通管理员，并验证自身与 super_admin 不可变保护；</li>
 *   <li>场景 2：L1 自定义超管（super1）隐藏创世与其他超管、可编辑自身基础资料但禁改角色/停用/改密、可管理普通管理员；</li>
 *   <li>场景 3：专职授权官（内置 secadmin + 自定义分部授权官 branch_sec_u）可分配全量菜单但严守 dataScope、超管与内置角色红线；</li>
 *   <li>场景 4：普通自定义管理员（mgr1）严格按自身 permCodes 子集与 dataScope 收敛，禁止越权改密接管同部门高权账号。</li>
 * </ul>
 * </p>
 */
class RbacFourScenarioAcceptanceTest {

    private final AtomicLong idGen = new AtomicLong(50000L);

    private Map<Long, SysDept> deptStore;
    private Map<Long, SysUser> userStore;
    private Map<Long, SysRole> roleStore;
    private Map<Long, SysMenu> menuStore;
    private List<SysUserRole> userRoleStore;
    private List<SysRoleMenu> roleMenuStore;
    private List<SysRoleDept> roleDeptStore;

    private SysDeptService deptService;
    private SysMenuService menuService;
    private SysRolePermService rolePermService;
    private SysUserService userService;
    private PermissionChecker permissionChecker;

    @BeforeAll
    static void initMybatisMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysDept.class);
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, SysRole.class);
        TableInfoHelper.initTableInfo(assistant, SysMenu.class);
        TableInfoHelper.initTableInfo(assistant, SysUserRole.class);
        TableInfoHelper.initTableInfo(assistant, SysRoleMenu.class);
        TableInfoHelper.initTableInfo(assistant, SysRoleDept.class);
    }

    @BeforeEach
    void setUp() {
        deptStore = new LinkedHashMap<>();
        userStore = new LinkedHashMap<>();
        roleStore = new LinkedHashMap<>();
        menuStore = new LinkedHashMap<>();
        userRoleStore = new ArrayList<>();
        roleMenuStore = new ArrayList<>();
        roleDeptStore = new ArrayList<>();

        SysDeptMapper deptMapper = createEntityMapper(SysDeptMapper.class, deptStore, this::deptField);
        SysUserMapper userMapper = createEntityMapper(SysUserMapper.class, userStore, this::userField);
        SysRoleMapper roleMapper = createEntityMapper(SysRoleMapper.class, roleStore, this::roleField);
        SysMenuMapper menuMapper = createEntityMapper(SysMenuMapper.class, menuStore, this::menuField);
        SysUserRoleMapper userRoleMapper = createJoinMapper(SysUserRoleMapper.class, userRoleStore, this::userRoleField);
        SysRoleMenuMapper roleMenuMapper = createJoinMapper(SysRoleMenuMapper.class, roleMenuStore, this::roleMenuField);
        SysRoleDeptMapper roleDeptMapper = createJoinMapper(SysRoleDeptMapper.class, roleDeptStore, this::roleDeptField);

        TokenSessionManager tokenSessionManager = mock(TokenSessionManager.class);
        when(tokenSessionManager.getOnlineUserIds()).thenReturn(Collections.emptySet());
        ServerCryptoService cryptoService = mock(ServerCryptoService.class);
        RedisUtils redisUtils = mock(RedisUtils.class);
        SysConfigService configService = mock(SysConfigService.class);
        when(configService.getValue(eq(SysConfigService.KEY_PWD_DEFAULT_INIT), anyString())).thenReturn("Trust@14723");

        deptService = new SysDeptService(deptMapper, userMapper, roleDeptMapper, roleMapper, userRoleMapper, tokenSessionManager);
        menuService = new SysMenuService(menuMapper, roleMenuMapper, userRoleMapper, roleMapper, tokenSessionManager);
        rolePermService = new SysRolePermService(
                roleMapper, menuMapper, roleMenuMapper, roleDeptMapper, userRoleMapper, deptService, tokenSessionManager);
        userService = new SysUserService(
                userMapper, roleMapper, userRoleMapper, deptService, rolePermService,
                cryptoService, tokenSessionManager, redisUtils, configService);
        permissionChecker = new PermissionChecker();

        seedInitialPlatformData();
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void runAllFourRbacAcceptanceScenariosEndToEnd() {
        // =========================================================================
        // 场景 1：L0 创世超管（admin）登录验收
        // =========================================================================
        LoginUser adminSession = loginAsUser(10001L);
        assertTrue(adminSession.isBuiltinSuperAdmin());
        assertFalse(adminSession.isCustomSuperAdmin());
        assertTrue(permissionChecker.has("sys:user:create"));
        assertTrue(permissionChecker.has("biz:order:view"));

        // 1.1 仅 L0 创世超管在分配角色下拉中可见 super_admin
        List<String> adminEnabledRoleCodes = rolePermService.listEnabledRoles().stream().map(SysRole::getRoleCode).toList();
        assertTrue(adminEnabledRoleCodes.contains(LoginUser.SUPER_ADMIN_ROLE));

        // 1.2 创建两个自定义超管 super1、super2
        Long super1Id = createUser("super1", "自定义超管一号", 100L, List.of(20001L));
        Long super2Id = createUser("super2", "自定义超管二号", 100L, List.of(20001L));

        // 1.3 创建：普通部门管理员角色 dept_mgr、自定义分部专职授权官角色 branch_sec、研发部高权角色 high_ops
        Long deptMgrRoleId = createRole("dept_mgr", "研发部门管理员", DataScopeHelper.SCOPE_DEPT_AND_CHILD);
        grantRoleMenus(deptMgrRoleId, List.of(
                30100L, 30110L, 30112L, 30113L, 30114L, 30118L, 30120L, 30121L, 30124L));

        Long branchSecRoleId = createRole("branch_sec", "研发分部安全授权官", DataScopeHelper.SCOPE_DEPT_AND_CHILD);
        grantRoleMenus(branchSecRoleId, List.of(
                30100L, 30110L, 30112L, 30118L, 30120L, 30121L, 30122L, 30123L, 30124L));

        Long highOpsRoleId = createRole("high_ops", "平台高权运维", DataScopeHelper.SCOPE_ALL);
        grantRoleMenus(highOpsRoleId, List.of(30100L, 30140L, 30141L, 30170L, 30172L));

        // 1.4 创建各测试账号
        Long mgr1Id = createUser("mgr1", "研发普通管理员", 101L, List.of(deptMgrRoleId));
        Long branchSecUserId = createUser("branch_sec_u", "研发分部授权官", 101L, List.of(branchSecRoleId));
        Long devStaffId = createUser("dev_staff", "研发普通员工", 101L, Collections.emptyList());
        Long finStaffId = createUser("fin_staff", "财务普通员工", 102L, Collections.emptyList());
        Long highDevOpsId = createUser("high_dev_ops", "研发高权账号", 101L, List.of(highOpsRoleId));

        // 1.5 创世 admin 自身与 super_admin 角色受不可变保护（连 admin 自己也不可经用户/角色管理篡改）
        assertThrows(BizException.class, () -> userService.saveUser(editUserDto(10001L, "admin", "被改名", 100L, 1, List.of(20001L))));
        assertThrows(BizException.class, () -> userService.deleteUser(10001L));
        assertThrows(BizException.class, () -> userService.resetUserPassword(resetPwdDto(10001L)));
        assertThrows(BizException.class, () -> userService.forceKickUser(10001L));
        assertThrows(BizException.class, () -> rolePermService.saveRole(editRoleDto(20001L, "super_admin", "改名超管", 1, 1)));
        assertThrows(BizException.class, () -> rolePermService.deleteRole(20001L));
        assertThrows(BizException.class, () -> grantRoleMenus(20001L, List.of(30100L)));

        // 1.6 L0 创世超管可见全部用户（包含 admin、super1、super2）
        Set<String> adminVisibleAccounts = queryAllVisibleUserAccounts();
        assertTrue(adminVisibleAccounts.containsAll(Set.of("admin", "super1", "super2", "mgr1", "fin_staff")));

        // =========================================================================
        // 场景 2：L1 自定义超管（super1）登录验收
        // =========================================================================
        LoginUser super1Session = loginAsUser(super1Id);
        assertTrue(super1Session.isSuperAdmin());
        assertFalse(super1Session.isBuiltinSuperAdmin());
        assertTrue(super1Session.isCustomSuperAdmin());

        // 2.1 用户列表可见自己与全部非超管账号，严格隐藏 admin 与另一个自定义超管 super2
        Set<String> super1VisibleAccounts = queryAllVisibleUserAccounts();
        assertTrue(super1VisibleAccounts.contains("super1"));
        assertTrue(super1VisibleAccounts.contains("mgr1"));
        assertTrue(super1VisibleAccounts.contains("fin_staff"));
        assertFalse(super1VisibleAccounts.contains("admin"));
        assertFalse(super1VisibleAccounts.contains("super2"));

        // 2.2 分配角色下拉框隐藏 super_admin，且接口严禁对外分配 super_admin
        List<String> super1EnabledRoleCodes = rolePermService.listEnabledRoles().stream().map(SysRole::getRoleCode).toList();
        assertFalse(super1EnabledRoleCodes.contains(LoginUser.SUPER_ADMIN_ROLE));
        assertThrows(BizException.class, () -> createUser("evil_super", "违规超管", 100L, List.of(20001L)));

        // 2.3 严禁操作创世 admin 或同级自定义超管 super2，严禁修改 super_admin 角色
        assertThrows(BizException.class, () -> userService.saveUser(editUserDto(10001L, "admin", "篡改", 100L, 1, List.of(20001L))));
        assertThrows(BizException.class, () -> userService.deleteUser(super2Id));
        assertThrows(BizException.class, () -> userService.resetUserPassword(resetPwdDto(super2Id)));
        assertThrows(BizException.class, () -> userService.forceKickUser(super2Id));
        assertThrows(BizException.class, () -> userService.saveUser(editUserDto(super2Id, "super2", "改名", 100L, 1, List.of(20001L))));
        assertThrows(BizException.class, () -> rolePermService.saveRole(editRoleDto(20001L, "super_admin", "改名", 1, 1)));

        // 2.4 可编辑自身基础资料（角色不变），但禁改自身角色、禁停用/删除/重置自身密码/踢出自己
        assertDoesNotThrow(() -> userService.saveUser(editUserDto(super1Id, "super1", "自定义超管一号-已更新", 100L, 1, List.of(20001L))));
        assertEquals("自定义超管一号-已更新", userStore.get(super1Id).getUserName());
        assertThrows(BizException.class, () -> userService.saveUser(editUserDto(super1Id, "super1", "自降权", 100L, 1, List.of(deptMgrRoleId))));
        assertThrows(BizException.class, () -> userService.saveUser(editUserDto(super1Id, "super1", "自停用", 100L, 0, List.of(20001L))));
        assertThrows(BizException.class, () -> userService.deleteUser(super1Id));
        assertThrows(BizException.class, () -> userService.resetUserPassword(resetPwdDto(super1Id)));
        assertThrows(BizException.class, () -> userService.forceKickUser(super1Id));

        // 2.5 可正常管理普通管理员与普通员工
        assertDoesNotThrow(() -> userService.saveUser(editUserDto(mgr1Id, "mgr1", "研发普通管理员-已编辑", 101L, 1, List.of(deptMgrRoleId))));
        assertDoesNotThrow(() -> userService.resetUserPassword(resetPwdDto(devStaffId)));

        // =========================================================================
        // 场景 3：专职授权官（内置 secadmin + 自定义分部授权官 branch_sec_u）登录验收
        // =========================================================================
        // 3A. 内置 secadmin（dataScope = 1 全部）
        LoginUser secAdminSession = loginAsUser(10003L);
        assertTrue(secAdminSession.isSecurityGrantAdmin());
        assertFalse(secAdminSession.isSuperAdmin());

        // 3A.1 可见全量启用菜单（含业务菜单、部门、审计）
        Set<Long> secTreeIds = collectPermTreeIds(rolePermService.listFullPermTree());
        assertTrue(secTreeIds.containsAll(Set.of(30105L, 30210L, 40100L)));

        // 3A.2 隐藏 super_admin 且禁止探测 super_admin 权限/部门、禁止修改内置角色
        assertFalse(rolePermService.listAllRoles().stream().anyMatch(r -> LoginUser.SUPER_ADMIN_ROLE.equals(r.getRoleCode())));
        assertFalse(rolePermService.listEnabledRoles().stream().anyMatch(r -> LoginUser.SUPER_ADMIN_ROLE.equals(r.getRoleCode())));
        assertThrows(BizException.class, () -> rolePermService.listPermIdsByRoleId(20001L));
        assertThrows(BizException.class, () -> rolePermService.listDeptIdsByRoleId(20001L));
        assertThrows(BizException.class, () -> rolePermService.saveRole(editRoleDto(20002L, "sys_admin", "篡改系统员", 1, 1)));
        assertThrows(BizException.class, () -> grantRoleMenus(20002L, List.of(30100L)));

        // 3A.3 可新建自定义角色并分配全量菜单（含业务菜单与审计菜单），并分配给普通员工
        Long secCreatedRoleId = createRole("sec_biz_all", "全站业务专员", DataScopeHelper.SCOPE_ALL);
        assertDoesNotThrow(() -> grantRoleMenus(secCreatedRoleId, List.of(30100L, 30105L, 30200L, 30210L, 40100L)));
        assertDoesNotThrow(() -> userService.saveUser(editUserDto(finStaffId, "fin_staff", "财务普通员工", 102L, 1, List.of(secCreatedRoleId))));

        // 3A.4 依然绝对碰不到创世 admin、自定义超管 super1、其他内置账号 sysadmin、也不可改自身角色
        assertThrows(BizException.class, () -> userService.saveUser(editUserDto(10001L, "admin", "篡改", 100L, 1, List.of(20001L))));
        assertThrows(BizException.class, () -> userService.saveUser(editUserDto(super1Id, "super1", "篡改", 100L, 1, List.of(20001L))));
        assertThrows(BizException.class, () -> userService.saveUser(editUserDto(10002L, "sysadmin", "篡改", 100L, 1, List.of(20002L))));
        assertThrows(BizException.class, () -> userService.saveUser(editUserDto(10003L, "secadmin", "自改角色", 100L, 1, List.of(20003L, secCreatedRoleId))));

        // 3B. 自定义分部授权官 branch_sec_u（研发中心 101，完整 6 个核心权限，dataScope = 3 本部门及以下）
        LoginUser branchSecSession = loginAsUser(branchSecUserId);
        assertTrue(branchSecSession.isSecurityGrantAdmin());
        assertFalse(branchSecSession.isDataScopeAll());
        assertEquals(Set.of(101L), branchSecSession.getDataScopeDeptIds());

        // 3B.1 同样可见全量启用菜单，并在研发部数据范围内新建/授权业务角色
        Set<Long> branchSecTreeIds = collectPermTreeIds(rolePermService.listFullPermTree());
        assertTrue(branchSecTreeIds.containsAll(Set.of(30105L, 30210L, 40100L)));
        Long devBizRoleId = createRole("dev_biz_role", "研发业务员", DataScopeHelper.SCOPE_DEPT_ONLY);
        assertDoesNotThrow(() -> grantRoleMenus(devBizRoleId, List.of(30100L, 30105L, 40100L)));

        // 3B.2 严禁突破自身 dataScope：不能创建“全部数据权限”角色，不能操作财务部员工，列表不可见财务部或超管
        assertThrows(BizException.class, () -> createRole("evil_all_scope", "越权全量角色", DataScopeHelper.SCOPE_ALL));
        assertThrows(BizException.class, () -> grantRoleMenus(secCreatedRoleId, List.of(40100L)));
        Set<String> branchSecVisibleAccounts = queryAllVisibleUserAccounts();
        assertTrue(branchSecVisibleAccounts.containsAll(Set.of("branch_sec_u", "mgr1", "dev_staff", "high_dev_ops")));
        assertFalse(branchSecVisibleAccounts.contains("fin_staff"));
        assertFalse(branchSecVisibleAccounts.contains("admin"));
        assertFalse(branchSecVisibleAccounts.contains("super1"));
        assertThrows(BizException.class, () -> userService.saveUser(editUserDto(finStaffId, "fin_staff", "越权跨部门", 102L, 1, List.of(devBizRoleId))));

        // =========================================================================
        // 场景 4：普通自定义管理员（mgr1）登录验收
        // =========================================================================
        LoginUser mgr1Session = loginAsUser(mgr1Id);
        assertFalse(mgr1Session.isSuperAdmin());
        assertFalse(mgr1Session.isSecurityGrantAdmin());
        assertEquals(Set.of(101L), mgr1Session.getDataScopeDeptIds());

        // 4.1 权限树仅展示自身已拥有的菜单子树，绝不露出高权菜单与业务菜单
        Set<Long> mgr1TreeIds = collectPermTreeIds(rolePermService.listFullPermTree());
        assertTrue(mgr1TreeIds.contains(30110L));
        assertFalse(mgr1TreeIds.contains(30141L)); // sys:config:update
        assertFalse(mgr1TreeIds.contains(30172L)); // sys:upgrade:exec
        assertFalse(mgr1TreeIds.contains(30210L)); // sys:audit:view
        assertFalse(mgr1TreeIds.contains(40100L)); // biz:order:view

        // 4.2 可分配角色下拉仅包含权限与数据范围都在自身上限内的角色
        Set<String> mgr1AssignableRoleCodes = rolePermService.listEnabledRoles().stream()
                .map(SysRole::getRoleCode).collect(Collectors.toSet());
        assertTrue(mgr1AssignableRoleCodes.contains("dept_mgr"));
        assertFalse(mgr1AssignableRoleCodes.contains("super_admin"));
        assertFalse(mgr1AssignableRoleCodes.contains("sys_admin"));
        assertFalse(mgr1AssignableRoleCodes.contains("sec_admin"));
        assertFalse(mgr1AssignableRoleCodes.contains("high_ops"));
        assertFalse(mgr1AssignableRoleCodes.contains("sec_biz_all"));

        // 4.3 不能建超范围角色，不能向角色授予未拥有权限，但可在自身权限子集内建下级角色
        assertThrows(BizException.class, () -> createRole("mgr_all_scope", "越权全量", DataScopeHelper.SCOPE_ALL));
        Long devSubRoleId = createRole("dev_viewer", "研发只读员", DataScopeHelper.SCOPE_DEPT_ONLY);
        assertThrows(BizException.class, () -> grantRoleMenus(devSubRoleId, List.of(30100L, 30141L)));
        assertThrows(BizException.class, () -> grantRoleMenus(devSubRoleId, List.of(30100L, 40100L)));
        assertDoesNotThrow(() -> grantRoleMenus(devSubRoleId, List.of(30100L, 30110L)));

        // 4.4 严禁改密/编辑/删除同部门更高权限账号 high_dev_ops（防账号接管提权），严禁跨部门操作 fin_staff
        assertThrows(BizException.class, () -> userService.resetUserPassword(resetPwdDto(highDevOpsId)));
        assertThrows(BizException.class, () -> userService.saveUser(editUserDto(highDevOpsId, "high_dev_ops", "篡改", 101L, 1, List.of(highOpsRoleId))));
        assertThrows(BizException.class, () -> userService.deleteUser(highDevOpsId));
        assertThrows(BizException.class, () -> userService.resetUserPassword(resetPwdDto(finStaffId)));

        // 4.5 正常操作同部门低权员工 dev_staff（分配下级角色、重置密码）成功；禁止改自身角色或重置自身密码
        assertDoesNotThrow(() -> userService.saveUser(editUserDto(devStaffId, "dev_staff", "研发员工-已赋权", 101L, 1, List.of(devSubRoleId))));
        assertDoesNotThrow(() -> userService.resetUserPassword(resetPwdDto(devStaffId)));
        assertThrows(BizException.class, () -> userService.saveUser(editUserDto(mgr1Id, "mgr1", "自改角色", 101L, 1, List.of(devSubRoleId))));
        assertThrows(BizException.class, () -> userService.resetUserPassword(resetPwdDto(mgr1Id)));

        // =========================================================================
        // 场景 5：菜单管理真实闭环（sysadmin 停用自身菜单 -> 重登 -> 仍可在管理树看到并重新启用，同时严禁触碰共享目录/高权菜单）
        // =========================================================================
        loginAsUser(10002L); // sysadmin
        Set<Long> sysAdminManageMenuIds = collectMenuTreeIds(menuService.listManageMenuTree(null));
        assertTrue(sysAdminManageMenuIds.contains(30105L));  // 组织部门
        assertFalse(sysAdminManageMenuIds.contains(30210L)); // 审计日志查询（无权）

        // 5.1 禁止隐藏含他人子权限的共享目录「系统核心管理」
        MenuSaveDTO hideSharedDir = new MenuSaveDTO();
        hideSharedDir.setId(30100L);
        hideSharedDir.setParentId(0L);
        hideSharedDir.setMenuName("系统核心管理");
        hideSharedDir.setMenuType(1);
        hideSharedDir.setPermCode("sys:dir:manage");
        hideSharedDir.setVisibleFlag(0);
        hideSharedDir.setStatusFlag(1);
        assertThrows(BizException.class, () -> menuService.saveMenu(hideSharedDir));

        // 5.2 停用自身拥有的叶子页面「组织部门(30105)」-> 重登后侧边栏消失，但在菜单管理树仍可见且可重新启用
        MenuSaveDTO disableOwnMenu = new MenuSaveDTO();
        disableOwnMenu.setId(30105L);
        disableOwnMenu.setParentId(30100L);
        disableOwnMenu.setMenuName("组织部门");
        disableOwnMenu.setMenuType(2);
        disableOwnMenu.setPermCode("sys:dept:view");
        disableOwnMenu.setRoutePath("/system/dept");
        disableOwnMenu.setStatusFlag(0);
        assertDoesNotThrow(() -> menuService.saveMenu(disableOwnMenu));

        // 模拟停用后会话重登：permCodes 不再含 sys:dept:view，但仍可在管理树看到并恢复启用
        LoginUser sysAdminRelogin = loginAsUser(10002L);
        assertFalse(sysAdminRelogin.getPermCodes().contains("sys:dept:view"));
        assertFalse(collectMenuTreeIds(menuService.buildUserNavMenuTree(10002L, false)).contains(30105L));
        assertTrue(collectMenuTreeIds(menuService.listManageMenuTree(null)).contains(30105L));

        disableOwnMenu.setStatusFlag(1);
        assertDoesNotThrow(() -> menuService.saveMenu(disableOwnMenu));
        LoginUser sysAdminRestored = loginAsUser(10002L);
        assertTrue(sysAdminRestored.getPermCodes().contains("sys:dept:view"));
        assertTrue(collectMenuTreeIds(menuService.buildUserNavMenuTree(10002L, false)).contains(30105L));
    }

    /* ==================== 场景辅助方法 ==================== */

    private LoginUser loginAsUser(Long userId) {
        SysUser user = userStore.get(userId);
        assertNotNull(user, "用户不存在: " + userId);
        var bundle = rolePermService.loadRoleAndPermCodesByUserId(user.getId(), user.getDeptId());
        LoginUser lu = new LoginUser();
        lu.setUserId(user.getId());
        lu.setDeptId(user.getDeptId());
        lu.setUserAccount(user.getUserAccount());
        lu.setUserName(user.getUserName());
        lu.setRoleCodes(bundle.roleCodes());
        lu.setPermCodes(bundle.permCodes());
        lu.setDataScopeAll(bundle.dataScopeAll());
        lu.setDataScopeSelfOnly(bundle.dataScopeSelfOnly());
        lu.setDataScopeDeptIds(bundle.dataScopeDeptIds());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(lu, null, lu.getAuthorities()));
        return lu;
    }

    private Long createUser(String account, String name, Long deptId, List<Long> roleIds) {
        UserSaveDTO dto = new UserSaveDTO();
        dto.setUserAccount(account);
        dto.setUserName(name);
        dto.setDeptId(deptId);
        dto.setUseDefaultPassword(true);
        dto.setStatusFlag(1);
        dto.setRoleIds(roleIds);
        return userService.saveUser(dto);
    }

    private UserSaveDTO editUserDto(Long id, String account, String name, Long deptId, int status, List<Long> roleIds) {
        UserSaveDTO dto = new UserSaveDTO();
        dto.setId(id);
        dto.setUserAccount(account);
        dto.setUserName(name);
        dto.setDeptId(deptId);
        dto.setStatusFlag(status);
        dto.setRoleIds(roleIds);
        return dto;
    }

    private UserResetPwdDTO resetPwdDto(Long userId) {
        UserResetPwdDTO dto = new UserResetPwdDTO();
        dto.setUserId(userId);
        return dto;
    }

    private Long createRole(String code, String name, int dataScope) {
        RoleSaveDTO dto = new RoleSaveDTO();
        dto.setRoleCode(code);
        dto.setRoleName(name);
        dto.setDataScope(dataScope);
        dto.setSortOrder(20);
        dto.setStatusFlag(1);
        rolePermService.saveRole(dto);
        return roleStore.values().stream()
                .filter(r -> code.equalsIgnoreCase(r.getRoleCode()))
                .map(SysRole::getId)
                .findFirst()
                .orElseThrow();
    }

    private RoleSaveDTO editRoleDto(Long id, String code, String name, int dataScope, int status) {
        RoleSaveDTO dto = new RoleSaveDTO();
        dto.setId(id);
        dto.setRoleCode(code);
        dto.setRoleName(name);
        dto.setDataScope(dataScope);
        dto.setStatusFlag(status);
        dto.setSortOrder(10);
        return dto;
    }

    private void grantRoleMenus(Long roleId, List<Long> menuIds) {
        RoleGrantPermDTO dto = new RoleGrantPermDTO();
        dto.setRoleId(roleId);
        dto.setPermIds(menuIds);
        rolePermService.grantRolePerms(dto);
    }

    private Set<String> queryAllVisibleUserAccounts() {
        UserQueryDTO q = new UserQueryDTO();
        q.setPageNum(1);
        q.setPageSize(100);
        PageResult<UserVO> page = userService.pageUsers(q);
        return page.getRecords().stream().map(UserVO::getUserAccount).collect(Collectors.toSet());
    }

    private Set<Long> collectMenuTreeIds(List<MenuTreeVO> nodes) {
        Set<Long> ids = new HashSet<>();
        if (nodes == null) {
            return ids;
        }
        for (MenuTreeVO n : nodes) {
            ids.add(n.getId());
            ids.addAll(collectMenuTreeIds(n.getChildren()));
        }
        return ids;
    }

    private Set<Long> collectPermTreeIds(List<PermTreeVO> nodes) {
        Set<Long> ids = new HashSet<>();
        if (nodes == null) {
            return ids;
        }
        for (PermTreeVO n : nodes) {
            ids.add(n.getId());
            ids.addAll(collectPermTreeIds(n.getChildren()));
        }
        return ids;
    }

    /* ==================== 预置数据（对齐 sql/init_mysql.sql） ==================== */

    private void seedInitialPlatformData() {
        addDept(100L, 0L, "0", "平台总部");
        addDept(101L, 100L, "0,100", "研发中心");
        addDept(102L, 100L, "0,100", "财务部");

        addRole(20001L, "super_admin", "超级管理员", 1, 1, 1);
        addRole(20002L, "sys_admin", "系统管理员", 1, 2, 1);
        addRole(20003L, "sec_admin", "安全保密管理员", 1, 3, 1);
        addRole(20004L, "aud_admin", "安全审计员", 1, 4, 1);

        addUser(10001L, 100L, "admin", "超级管理员");
        addUser(10002L, 100L, "sysadmin", "系统管理员");
        addUser(10003L, 100L, "secadmin", "安全保密管理员");
        addUser(10004L, 100L, "audadmin", "安全审计员");

        userRoleStore.add(new SysUserRole(10001L, 20001L, null));
        userRoleStore.add(new SysUserRole(10002L, 20002L, null));
        userRoleStore.add(new SysUserRole(10003L, 20003L, null));
        userRoleStore.add(new SysUserRole(10004L, 20004L, null));

        addMenu(30100L, 0L, "系统核心管理", 1, "sys:dir:manage");
        addMenu(30105L, 30100L, "组织部门", 2, "sys:dept:view");
        addMenu(30106L, 30105L, "新增部门", 3, "sys:dept:create");
        addMenu(30107L, 30105L, "编辑部门", 3, "sys:dept:update");
        addMenu(30108L, 30105L, "删除部门", 3, "sys:dept:delete");
        addMenu(30110L, 30100L, "用户管理", 2, "sys:user:view");
        addMenu(30111L, 30110L, "新增用户", 3, "sys:user:create");
        addMenu(30112L, 30110L, "编辑用户", 3, "sys:user:update");
        addMenu(30113L, 30110L, "删除用户", 3, "sys:user:delete");
        addMenu(30114L, 30110L, "重置密码", 3, "sys:user:reset-pwd");
        addMenu(30115L, 30110L, "解除锁定", 3, "sys:user:unlock");
        addMenu(30116L, 30110L, "强制下线", 3, "sys:user:kick");
        addMenu(30118L, 30110L, "分配用户角色", 3, "sys:user:assign-role");
        addMenu(30120L, 30100L, "角色与权限", 2, "sys:role:view");
        addMenu(30121L, 30120L, "新增角色", 3, "sys:role:create");
        addMenu(30122L, 30120L, "编辑角色", 3, "sys:role:update");
        addMenu(30123L, 30120L, "删除角色", 3, "sys:role:delete");
        addMenu(30124L, 30120L, "分配权限", 3, "sys:role:grant");
        addMenu(30125L, 30100L, "菜单与权限", 2, "sys:menu:view");
        addMenu(30140L, 30100L, "安全与系统参数", 2, "sys:config:view");
        addMenu(30141L, 30140L, "修改参数配置", 3, "sys:config:update");
        addMenu(30170L, 30100L, "系统升级管理", 2, "sys:upgrade:view");
        addMenu(30172L, 30170L, "执行系统升级", 3, "sys:upgrade:exec");
        addMenu(30200L, 0L, "安全审计中心", 1, "sys:dir:audit");
        addMenu(30210L, 30200L, "审计日志查询", 2, "sys:audit:view");
        addMenu(30211L, 30210L, "导出审计日志", 3, "sys:audit:export");
        addMenu(40100L, 0L, "业务订单管理", 2, "biz:order:view");

        // 三员内置绑定
        bindMenus(20002L, 30100L, 30105L, 30106L, 30107L, 30108L, 30110L, 30111L, 30112L, 30113L, 30114L, 30115L, 30116L, 30125L, 30170L, 30172L);
        bindMenus(20003L, 30100L, 30110L, 30112L, 30115L, 30116L, 30118L, 30120L, 30121L, 30122L, 30123L, 30124L, 30140L, 30141L);
        bindMenus(20004L, 30200L, 30210L, 30211L);
    }

    private void addDept(Long id, Long parentId, String ancestors, String name) {
        SysDept d = new SysDept();
        d.setId(id);
        d.setParentId(parentId);
        d.setAncestors(ancestors);
        d.setDeptName(name);
        d.setStatusFlag(1);
        d.setSortOrder(1);
        deptStore.put(id, d);
    }

    private void addRole(Long id, String code, String name, int dataScope, int sort, int builtin) {
        SysRole r = new SysRole();
        r.setId(id);
        r.setRoleCode(code);
        r.setRoleName(name);
        r.setDataScope(dataScope);
        r.setSortOrder(sort);
        r.setStatusFlag(1);
        r.setBuiltinFlag(builtin);
        roleStore.put(id, r);
    }

    private void addUser(Long id, Long deptId, String account, String name) {
        SysUser u = new SysUser();
        u.setId(id);
        u.setDeptId(deptId);
        u.setUserAccount(account);
        u.setUserName(name);
        u.setStatusFlag(1);
        u.setPwdErrorCount(0);
        userStore.put(id, u);
    }

    private void addMenu(Long id, Long parentId, String name, int type, String permCode) {
        SysMenu m = new SysMenu();
        m.setId(id);
        m.setParentId(parentId);
        m.setMenuName(name);
        m.setMenuType(type);
        m.setPermCode(permCode);
        m.setStatusFlag(1);
        m.setVisibleFlag(1);
        m.setSortOrder(1);
        menuStore.put(id, m);
    }

    private void bindMenus(Long roleId, Long... menuIds) {
        for (Long mid : menuIds) {
            roleMenuStore.add(new SysRoleMenu(roleId, mid, null));
        }
    }

    /* ==================== 轻量内存 Mapper 代理（直接解析 MyBatis-Plus Wrapper SQL 语义） ==================== */

    @SuppressWarnings("unchecked")
    private <M, E> M createEntityMapper(
            Class<M> mapperInterface,
            Map<Long, E> store,
            Function<E, Map<String, Object>> fieldExtractor) {
        return (M) Proxy.newProxyInstance(
                mapperInterface.getClassLoader(),
                new Class<?>[]{mapperInterface},
                (proxy, method, args) -> switch (method.getName()) {
                    case "selectById" -> store.get(asLong(args[0]));
                    case "selectList" -> filterList(store.values(), (Wrapper<?>) args[0], fieldExtractor);
                    case "selectOne" -> {
                        List<E> matched = filterList(store.values(), (Wrapper<?>) args[0], fieldExtractor);
                        yield matched.isEmpty() ? null : matched.get(0);
                    }
                    case "selectCount" -> (long) filterList(store.values(), (Wrapper<?>) args[0], fieldExtractor).size();
                    case "selectPage" -> {
                        IPage<E> page = (IPage<E>) args[0];
                        List<E> matched = filterList(store.values(), (Wrapper<?>) args[1], fieldExtractor);
                        page.setTotal(matched.size());
                        page.setRecords(matched);
                        yield page;
                    }
                    case "insert" -> {
                        E entity = (E) args[0];
                        Long id = assignIdIfAbsent(entity);
                        store.put(id, entity);
                        yield 1;
                    }
                    case "updateById" -> {
                        E entity = (E) args[0];
                        Long id = extractId(entity);
                        store.put(id, entity);
                        yield 1;
                    }
                    case "update" -> 1;
                    case "deleteById" -> {
                        Long id = args[0] instanceof Serializable ? asLong(args[0]) : extractId(args[0]);
                        yield store.remove(id) != null ? 1 : 0;
                    }
                    case "delete" -> {
                        List<E> toRemove = filterList(store.values(), (Wrapper<?>) args[0], fieldExtractor);
                        for (E e : toRemove) {
                            store.remove(extractId(e));
                        }
                        yield toRemove.size();
                    }
                    default -> throw new UnsupportedOperationException("Unexpected mapper method: " + method.getName());
                });
    }

    @SuppressWarnings("unchecked")
    private <M, E> M createJoinMapper(
            Class<M> mapperInterface,
            List<E> store,
            Function<E, Map<String, Object>> fieldExtractor) {
        return (M) Proxy.newProxyInstance(
                mapperInterface.getClassLoader(),
                new Class<?>[]{mapperInterface},
                (proxy, method, args) -> switch (method.getName()) {
                    case "selectList" -> filterList(store, (Wrapper<?>) args[0], fieldExtractor);
                    case "selectCount" -> (long) filterList(store, (Wrapper<?>) args[0], fieldExtractor).size();
                    case "insert" -> {
                        store.add((E) args[0]);
                        yield 1;
                    }
                    case "delete" -> {
                        List<E> toRemove = filterList(store, (Wrapper<?>) args[0], fieldExtractor);
                        store.removeAll(toRemove);
                        yield toRemove.size();
                    }
                    default -> throw new UnsupportedOperationException("Unexpected join mapper method: " + method.getName());
                });
    }

    private <E> List<E> filterList(
            Collection<E> all, Wrapper<?> wrapper, Function<E, Map<String, Object>> fieldExtractor) {
        if (wrapper == null) {
            return new ArrayList<>(all);
        }
        String sql = wrapper.getSqlSegment();
        if (sql == null || sql.isBlank()) {
            return new ArrayList<>(all);
        }
        int orderIdx = sql.toUpperCase(Locale.ROOT).indexOf(" ORDER BY ");
        String where = orderIdx >= 0 ? sql.substring(0, orderIdx).trim() : sql.trim();
        if (where.isEmpty()) {
            return new ArrayList<>(all);
        }
        Map<String, Object> params = (wrapper instanceof AbstractWrapper<?, ?, ?> aw)
                ? aw.getParamNameValuePairs()
                : Collections.emptyMap();
        return all.stream()
                .filter(item -> evalWhere(where, params, fieldExtractor.apply(item)))
                .collect(Collectors.toList());
    }

    private static final Pattern PARAM_TOKEN = Pattern.compile("#\\{ew\\.paramNameValuePairs\\.([^}]+)\\}");

    private boolean evalWhere(String expr, Map<String, Object> params, Map<String, Object> row) {
        String s = stripOuterParens(expr.trim());
        if ("1 = 0".equals(s) || "1=0".equals(s)) {
            return false;
        }
        List<String> orParts = splitTopLevel(s, " OR ");
        if (orParts.size() > 1) {
            for (String p : orParts) {
                if (evalWhere(p, params, row)) {
                    return true;
                }
            }
            return false;
        }
        List<String> andParts = splitTopLevel(s, " AND ");
        if (andParts.size() > 1) {
            for (String p : andParts) {
                if (!evalWhere(p, params, row)) {
                    return false;
                }
            }
            return true;
        }
        return evalAtom(s, params, row);
    }

    private boolean evalAtom(String atom, Map<String, Object> params, Map<String, Object> row) {
        String upper = atom.toUpperCase(Locale.ROOT);
        if (upper.contains(" NOT IN ")) {
            int idx = upper.indexOf(" NOT IN ");
            String col = atom.substring(0, idx).trim();
            List<Object> vals = extractParamList(atom.substring(idx + 8), params);
            Object actual = row.get(col);
            return vals.stream().noneMatch(v -> valuesEqual(actual, v));
        }
        if (upper.contains(" IN ")) {
            int idx = upper.indexOf(" IN ");
            String col = atom.substring(0, idx).trim();
            List<Object> vals = extractParamList(atom.substring(idx + 4), params);
            Object actual = row.get(col);
            return vals.stream().anyMatch(v -> valuesEqual(actual, v));
        }
        if (atom.contains("<>")) {
            String[] parts = atom.split("<>", 2);
            return !valuesEqual(row.get(parts[0].trim()), resolveSingleParam(parts[1].trim(), params));
        }
        if (atom.contains("=")) {
            String[] parts = atom.split("=", 2);
            return valuesEqual(row.get(parts[0].trim()), resolveSingleParam(parts[1].trim(), params));
        }
        return true;
    }

    private List<Object> extractParamList(String raw, Map<String, Object> params) {
        List<Object> list = new ArrayList<>();
        Matcher m = PARAM_TOKEN.matcher(raw);
        while (m.find()) {
            list.add(params.get(m.group(1)));
        }
        return list;
    }

    private Object resolveSingleParam(String raw, Map<String, Object> params) {
        Matcher m = PARAM_TOKEN.matcher(raw);
        if (m.find()) {
            return params.get(m.group(1));
        }
        return raw;
    }

    private static boolean valuesEqual(Object actual, Object expected) {
        if (actual == null && expected == null) {
            return true;
        }
        if (actual == null || expected == null) {
            return false;
        }
        if (actual instanceof Number a && expected instanceof Number b) {
            return a.longValue() == b.longValue();
        }
        if (actual instanceof String a && expected instanceof String b) {
            return a.equalsIgnoreCase(b);
        }
        return Objects.equals(actual, expected);
    }

    private static String stripOuterParens(String s) {
        while (s.startsWith("(") && s.endsWith(")")) {
            int depth = 0;
            boolean wrapsAll = true;
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '(') depth++;
                else if (c == ')') depth--;
                if (depth == 0 && i < s.length() - 1) {
                    wrapsAll = false;
                    break;
                }
            }
            if (!wrapsAll) break;
            s = s.substring(1, s.length() - 1).trim();
        }
        return s;
    }

    private static List<String> splitTopLevel(String s, String delimiter) {
        List<String> parts = new ArrayList<>();
        String upper = s.toUpperCase(Locale.ROOT);
        int depth = 0;
        int start = 0;
        for (int i = 0; i <= s.length() - delimiter.length(); i++) {
            char c = s.charAt(i);
            if (c == '(') depth++;
            else if (c == ')') depth--;
            if (depth == 0 && upper.startsWith(delimiter, i)) {
                parts.add(s.substring(start, i).trim());
                i += delimiter.length() - 1;
                start = i + 1;
            }
        }
        parts.add(s.substring(start).trim());
        return parts;
    }

    private Long assignIdIfAbsent(Object entity) {
        Long existing = extractId(entity);
        if (existing != null) {
            return existing;
        }
        Long next = idGen.incrementAndGet();
        try {
            entity.getClass().getMethod("setId", Long.class).invoke(entity, next);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
        return next;
    }

    private Long extractId(Object entity) {
        try {
            return (Long) entity.getClass().getMethod("getId").invoke(entity);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static Long asLong(Object val) {
        return val instanceof Number n ? n.longValue() : Long.valueOf(String.valueOf(val));
    }

    private Map<String, Object> deptField(SysDept d) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", d.getId());
        m.put("parent_id", d.getParentId());
        m.put("ancestors", d.getAncestors());
        m.put("dept_name", d.getDeptName());
        m.put("status_flag", d.getStatusFlag());
        return m;
    }

    private Map<String, Object> userField(SysUser u) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", u.getId());
        m.put("dept_id", u.getDeptId());
        m.put("user_account", u.getUserAccount());
        m.put("user_name", u.getUserName());
        m.put("status_flag", u.getStatusFlag());
        return m;
    }

    private Map<String, Object> roleField(SysRole r) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", r.getId());
        m.put("role_code", r.getRoleCode());
        m.put("role_name", r.getRoleName());
        m.put("data_scope", r.getDataScope());
        m.put("status_flag", r.getStatusFlag());
        m.put("builtin_flag", r.getBuiltinFlag());
        return m;
    }

    private Map<String, Object> menuField(SysMenu menu) {
        Map<String, Object> m = new HashMap<>();
        m.put("id", menu.getId());
        m.put("parent_id", menu.getParentId());
        m.put("menu_type", menu.getMenuType());
        m.put("perm_code", menu.getPermCode());
        m.put("status_flag", menu.getStatusFlag());
        return m;
    }

    private Map<String, Object> userRoleField(SysUserRole ur) {
        Map<String, Object> m = new HashMap<>();
        m.put("user_id", ur.getUserId());
        m.put("role_id", ur.getRoleId());
        return m;
    }

    private Map<String, Object> roleMenuField(SysRoleMenu rm) {
        Map<String, Object> m = new HashMap<>();
        m.put("role_id", rm.getRoleId());
        m.put("menu_id", rm.getMenuId());
        return m;
    }

    private Map<String, Object> roleDeptField(SysRoleDept rd) {
        Map<String, Object> m = new HashMap<>();
        m.put("role_id", rd.getRoleId());
        m.put("dept_id", rd.getDeptId());
        return m;
    }
}
