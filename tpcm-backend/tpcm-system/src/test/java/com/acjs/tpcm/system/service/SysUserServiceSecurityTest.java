package com.acjs.tpcm.system.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.acjs.tpcm.common.exception.BizException;
import com.acjs.tpcm.framework.cache.RedisUtils;
import com.acjs.tpcm.framework.security.manager.ServerCryptoService;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.system.domain.dto.UserResetPwdDTO;
import com.acjs.tpcm.system.domain.dto.ProfileUpdateDTO;
import com.acjs.tpcm.system.domain.dto.UserSaveDTO;
import com.acjs.tpcm.system.domain.entity.SysDept;
import com.acjs.tpcm.system.domain.entity.SysRole;
import com.acjs.tpcm.system.domain.entity.SysUser;
import com.acjs.tpcm.system.domain.entity.SysUserRole;
import com.acjs.tpcm.system.mapper.SysRoleMapper;
import com.acjs.tpcm.system.mapper.SysUserMapper;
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
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * {@link SysUserService} 纵向防越权与水平数据范围（IDOR）安全回归测试
 */
@ExtendWith(MockitoExtension.class)
class SysUserServiceSecurityTest {

    @Mock
    private SysUserMapper userMapper;
    @Mock
    private SysRoleMapper roleMapper;
    @Mock
    private SysUserRoleMapper userRoleMapper;
    @Mock
    private SysDeptService deptService;
    @Mock
    private SysRolePermService rolePermService;
    @Mock
    private ServerCryptoService serverCryptoService;
    @Mock
    private TokenSessionManager tokenSessionManager;
    @Mock
    private RedisUtils redisUtils;
    @Mock
    private SysConfigService configService;

    private SysUserService userService;

    @BeforeAll
    static void initMybatisPlusTableMeta() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, SysRole.class);
        TableInfoHelper.initTableInfo(assistant, SysUserRole.class);
    }

    @BeforeEach
    void setUp() {
        userService = new SysUserService(
                userMapper, roleMapper, userRoleMapper, deptService, rolePermService,
                serverCryptoService, tokenSessionManager, redisUtils, configService);
    }

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    private void mockLoginUser(Long userId, Set<String> roles, boolean dataScopeAll, Set<Long> deptIds) {
        mockLoginUser(userId, roles, Set.of(SysUserService.PERM_ASSIGN_ROLE), dataScopeAll, deptIds, false);
    }

    private void mockLoginUser(Long userId, Set<String> roles, boolean dataScopeAll, Set<Long> deptIds, boolean selfOnly) {
        mockLoginUser(userId, roles, Set.of(SysUserService.PERM_ASSIGN_ROLE), dataScopeAll, deptIds, selfOnly);
    }

    private void mockLoginUser(
            Long userId,
            Set<String> roles,
            Set<String> perms,
            boolean dataScopeAll,
            Set<Long> deptIds,
            boolean selfOnly) {
        LoginUser lu = new LoginUser();
        lu.setUserId(userId);
        lu.setUserAccount(Long.valueOf(10001L).equals(userId) ? "admin" : "tester_" + userId);
        lu.setRoleCodes(roles);
        lu.setPermCodes(perms);
        lu.setDataScopeAll(dataScopeAll);
        lu.setDataScopeDeptIds(deptIds);
        lu.setDataScopeSelfOnly(selfOnly);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(lu, null, Collections.emptyList()));
    }

    private static SysDept enabledDept(Long id, String name) {
        SysDept d = new SysDept();
        d.setId(id);
        d.setDeptName(name);
        d.setStatusFlag(1);
        return d;
    }

    @Test
    void shouldBlockNonSuperAdminFromAssigningSuperAdminRole() {
        mockLoginUser(200L, Set.of("ops_manager"), false, Set.of(101L));
        when(deptService.findDeptById(101L)).thenReturn(enabledDept(101L, "研发中心"));
        SysRole superRole = new SysRole();
        superRole.setId(20001L);
        superRole.setRoleCode(LoginUser.SUPER_ADMIN_ROLE);
        when(roleMapper.selectOne(any())).thenReturn(superRole);

        UserSaveDTO dto = new UserSaveDTO();
        dto.setUserAccount("evil_user");
        dto.setUserName("越权用户");
        dto.setDeptId(101L);
        dto.setRoleIds(List.of(20001L));

        BizException ex = assertThrows(BizException.class, () -> userService.saveUser(dto));
        assertTrue(ex.getMessage().contains("超级管理员角色"));
        verify(userMapper, never()).insert(any(SysUser.class));
    }

    @Test
    void shouldBlockNonSuperAdminFromResettingAdminPassword() {
        mockLoginUser(200L, Set.of("ops_manager"), true, Collections.emptySet());
        SysUser adminUser = new SysUser();
        adminUser.setId(10001L);
        adminUser.setUserAccount("admin");
        adminUser.setDeptId(100L);
        when(userMapper.selectById(10001L)).thenReturn(adminUser);

        UserResetPwdDTO dto = new UserResetPwdDTO();
        dto.setUserId(10001L);

        BizException ex = assertThrows(BizException.class, () -> userService.resetUserPassword(dto));
        assertTrue(ex.getMessage().contains("超级管理员"));
        verify(userMapper, never()).update(any(), any());
    }

    @Test
    void shouldResetUserPasswordToConfiguredDefaultPassword() {
        mockLoginUser(10001L, Set.of(LoginUser.SUPER_ADMIN_ROLE), true, Collections.emptySet());
        SysUser normalUser = new SysUser();
        normalUser.setId(400L);
        normalUser.setUserAccount("zhangsan");
        normalUser.setDeptId(100L);
        when(userMapper.selectById(400L)).thenReturn(normalUser);
        when(roleMapper.selectOne(any())).thenReturn(null);
        when(configService.getValue(SysConfigService.KEY_PWD_DEFAULT_INIT, "Trust@14723"))
                .thenReturn("Trust@14723");

        UserResetPwdDTO dto = new UserResetPwdDTO();
        dto.setUserId(400L);

        assertDoesNotThrow(() -> userService.resetUserPassword(dto));
        verify(configService).getValue(SysConfigService.KEY_PWD_DEFAULT_INIT, "Trust@14723");
        verify(serverCryptoService, never()).decryptPasswordPayload(any());
        verify(userMapper).update(isNull(), any());
    }

    @Test
    void shouldBlockHorizontalIdorOnOutOfScopeDepartmentUser() {
        // 当前操作者仅有 101 部门数据权限，尝试删除 102 部门用户必须被阻断
        mockLoginUser(200L, Set.of("ops_manager"), false, Set.of(101L));
        SysUser otherDeptUser = new SysUser();
        otherDeptUser.setId(300L);
        otherDeptUser.setUserAccount("sec_user");
        otherDeptUser.setDeptId(102L);
        when(userMapper.selectById(300L)).thenReturn(otherDeptUser);
        when(roleMapper.selectOne(any())).thenReturn(null);

        BizException ex = assertThrows(BizException.class, () -> userService.deleteUser(300L));
        assertTrue(ex.getMessage().contains("数据权限范围之外"));
        verify(userMapper, never()).deleteById(anyLong());
    }

    @Test
    void shouldBlockStrippingSuperAdminRoleFromBuiltinAdmin() {
        mockLoginUser(10001L, Set.of(LoginUser.SUPER_ADMIN_ROLE), true, Collections.emptySet());
        SysRole superRole = new SysRole();
        superRole.setId(20001L);
        superRole.setRoleCode(LoginUser.SUPER_ADMIN_ROLE);
        when(roleMapper.selectOne(any())).thenReturn(superRole);

        SysUser adminUser = new SysUser();
        adminUser.setId(10001L);
        adminUser.setUserAccount("admin");
        adminUser.setDeptId(100L);
        when(userMapper.selectById(10001L)).thenReturn(adminUser);

        UserSaveDTO dto = new UserSaveDTO();
        dto.setId(10001L);
        dto.setUserAccount("admin");
        dto.setUserName("超级管理员");
        dto.setDeptId(100L);
        dto.setStatusFlag(1);
        dto.setRoleIds(List.of(20002L)); // 试图移除 20001 超管角色

        BizException ex = assertThrows(BizException.class, () -> userService.saveUser(dto));
        assertTrue(ex.getMessage().contains("内置超级管理员账号受保护"));
        verify(userMapper, never()).updateById(any(SysUser.class));
    }

    @Test
    void shouldBlockNonSuperAdminFromAssigningRoleExceedingAuthority() {
        mockLoginUser(200L, Set.of("ops_manager"), false, Set.of(101L));
        when(deptService.findDeptById(101L)).thenReturn(enabledDept(101L, "研发中心"));
        SysRole superRole = new SysRole();
        superRole.setId(20001L);
        superRole.setRoleCode(LoginUser.SUPER_ADMIN_ROLE);
        when(roleMapper.selectOne(any())).thenReturn(superRole);

        SysRole auditorRole = new SysRole();
        auditorRole.setId(20003L);
        auditorRole.setRoleCode("aud_admin");
        auditorRole.setBuiltinFlag(1);
        auditorRole.setStatusFlag(1);
        auditorRole.setDataScope(1);
        when(roleMapper.selectList(any())).thenReturn(List.of(auditorRole));
        doThrow(new BizException("权限不足：非全部数据权限管理员不允许设置或操作“全部数据权限”角色"))
                .when(rolePermService).assertRoleAssignableToUser(eq(auditorRole), any(LoginUser.class));

        UserSaveDTO dto = new UserSaveDTO();
        dto.setUserAccount("new_auditor");
        dto.setUserName("越权审计员");
        dto.setDeptId(101L);
        dto.setRoleIds(List.of(20003L));

        BizException ex = assertThrows(BizException.class, () -> userService.saveUser(dto));
        assertTrue(ex.getMessage().contains("全部数据权限"));
        verify(userMapper, never()).insert(any(SysUser.class));
    }

    @Test
    void shouldAllowMultiRoleUnionDeptAndSelfScope() {
        // 同时拥有部门范围 {101} 与仅本人范围时，应按并集放行部门 101 内用户删除
        mockLoginUser(200L, Set.of("dept_mgr", "self_role"), false, Set.of(101L), true);
        SysUser deptUser = new SysUser();
        deptUser.setId(301L);
        deptUser.setUserAccount("member_101");
        deptUser.setDeptId(101L);
        when(userMapper.selectById(301L)).thenReturn(deptUser);
        when(roleMapper.selectOne(any())).thenReturn(null);
        when(userRoleMapper.selectList(any())).thenReturn(Collections.emptyList());

        assertDoesNotThrow(() -> userService.deleteUser(301L));
        verify(userMapper).deleteById(301L);
    }

    @Test
    void shouldRequireDeptAndBlockDisabledDeptOnCreateOrDeptChange() {
        mockLoginUser(10001L, Set.of(LoginUser.SUPER_ADMIN_ROLE), true, Collections.emptySet());

        // 1. 所属部门为空必须拒绝
        UserSaveDTO nullDeptDto = new UserSaveDTO();
        nullDeptDto.setUserAccount("no_dept_user");
        nullDeptDto.setUserName("无部门用户");
        nullDeptDto.setDeptId(null);
        BizException nullEx = assertThrows(BizException.class, () -> userService.saveUser(nullDeptDto));
        assertTrue(nullEx.getMessage().contains("请选择所属部门"));

        // 2. 新增用户选择已停用部门必须拒绝
        SysDept disabledDept = new SysDept();
        disabledDept.setId(109L);
        disabledDept.setDeptName("历史停用部门");
        disabledDept.setStatusFlag(0);
        when(deptService.findDeptById(109L)).thenReturn(disabledDept);

        UserSaveDTO disabledDeptDto = new UserSaveDTO();
        disabledDeptDto.setUserAccount("disabled_dept_user");
        disabledDeptDto.setUserName("停用部门用户");
        disabledDeptDto.setDeptId(109L);
        BizException disabledEx = assertThrows(BizException.class, () -> userService.saveUser(disabledDeptDto));
        assertTrue(disabledEx.getMessage().contains("已停用"));
        verify(userMapper, never()).insert(any(SysUser.class));

        // 3. 编辑用户未改动原停用部门时兼容放行
        SysUser existingInDisabled = new SysUser();
        existingInDisabled.setId(601L);
        existingInDisabled.setUserAccount("legacy_user");
        existingInDisabled.setUserName("老员工");
        existingInDisabled.setDeptId(109L);
        existingInDisabled.setStatusFlag(1);
        when(userMapper.selectById(601L)).thenReturn(existingInDisabled);
        when(roleMapper.selectOne(any())).thenReturn(null);
        when(userRoleMapper.selectList(any())).thenReturn(Collections.emptyList());

        UserSaveDTO editKeepDept = new UserSaveDTO();
        editKeepDept.setId(601L);
        editKeepDept.setUserAccount("legacy_user");
        editKeepDept.setUserName("老员工更新");
        editKeepDept.setDeptId(109L);
        editKeepDept.setStatusFlag(1);
        editKeepDept.setRoleIds(Collections.emptyList());
        assertDoesNotThrow(() -> userService.saveUser(editKeepDept));
        verify(userMapper).updateById(any(SysUser.class));
    }

    @Test
    void shouldBlockPureSelfOnlyOperatorFromCreatingNewUser() {
        mockLoginUser(200L, Set.of("self_only_role"), false, Collections.emptySet(), true);
        when(deptService.findDeptById(101L)).thenReturn(enabledDept(101L, "研发中心"));

        UserSaveDTO dto = new UserSaveDTO();
        dto.setUserAccount("shadow_user");
        dto.setUserName("幽灵账号");
        dto.setDeptId(101L);

        BizException ex = assertThrows(BizException.class, () -> userService.saveUser(dto));
        assertTrue(ex.getMessage().contains("仅本人数据权限"));
        verify(userMapper, never()).insert(any(SysUser.class));
    }

    @Test
    void shouldAllowCustomSuperAdminSelfBasicEditWhileBlockingPeerSuperAndRoleChanges() {
        // L1 自定义超管（非内置 admin）：可编辑自身基础资料，但不可修改自身角色、不可停用自身、不可分配 super_admin、不可操作其他超管
        mockLoginUser(10009L, Set.of(LoginUser.SUPER_ADMIN_ROLE), true, Collections.emptySet());
        when(deptService.findDeptById(100L)).thenReturn(enabledDept(100L, "平台总部"));
        SysRole superRole = new SysRole();
        superRole.setId(20001L);
        superRole.setRoleCode(LoginUser.SUPER_ADMIN_ROLE);
        when(roleMapper.selectOne(any())).thenReturn(superRole);

        // 1. 不可为新用户分配 super_admin 角色
        UserSaveDTO createSuperDto = new UserSaveDTO();
        createSuperDto.setUserAccount("another_super");
        createSuperDto.setUserName("另一个超管");
        createSuperDto.setDeptId(100L);
        createSuperDto.setRoleIds(List.of(20001L));
        BizException assignEx = assertThrows(BizException.class, () -> userService.saveUser(createSuperDto));
        assertTrue(assignEx.getMessage().contains("仅系统内置超级管理员允许分配超级管理员角色"));

        // 2. 不可操作其他自定义超管（删除 / 编辑均拒绝）
        SysUser peerSuper = new SysUser();
        peerSuper.setId(10010L);
        peerSuper.setUserAccount("peer_super");
        peerSuper.setDeptId(100L);
        when(userMapper.selectById(10010L)).thenReturn(peerSuper);
        when(userRoleMapper.selectList(any())).thenReturn(List.of(new SysUserRole(10010L, 20001L, null)));
        BizException deleteEx = assertThrows(BizException.class, () -> userService.deleteUser(10010L));
        assertTrue(deleteEx.getMessage().contains("仅系统内置超级管理员允许操作其他超级管理员账号"));
        verify(userMapper, never()).deleteById(10010L);

        // 3. 可维护自身基础信息（角色保持不变），但禁止修改自身角色
        SysUser selfSuper = new SysUser();
        selfSuper.setId(10009L);
        selfSuper.setUserAccount("tester_10009");
        selfSuper.setUserName("旧超管名");
        selfSuper.setDeptId(100L);
        selfSuper.setStatusFlag(1);
        when(userMapper.selectById(10009L)).thenReturn(selfSuper);
        when(userRoleMapper.selectList(any())).thenReturn(List.of(new SysUserRole(10009L, 20001L, null)));

        UserSaveDTO editSelfOk = new UserSaveDTO();
        editSelfOk.setId(10009L);
        editSelfOk.setUserAccount("tester_10009");
        editSelfOk.setUserName("新超管名");
        editSelfOk.setDeptId(100L);
        editSelfOk.setStatusFlag(1);
        editSelfOk.setRoleIds(List.of(20001L));
        assertDoesNotThrow(() -> userService.saveUser(editSelfOk));
        verify(userMapper).updateById(selfSuper);

        UserSaveDTO editSelfStripRole = new UserSaveDTO();
        editSelfStripRole.setId(10009L);
        editSelfStripRole.setUserAccount("tester_10009");
        editSelfStripRole.setUserName("新超管名");
        editSelfStripRole.setDeptId(100L);
        editSelfStripRole.setStatusFlag(1);
        editSelfStripRole.setRoleIds(Collections.emptyList());
        BizException selfRoleEx = assertThrows(BizException.class, () -> userService.saveUser(editSelfStripRole));
        assertTrue(selfRoleEx.getMessage().contains("自身的角色"));

        // 4. 禁止在用户管理中重置自身密码
        UserResetPwdDTO resetSelf = new UserResetPwdDTO();
        resetSelf.setUserId(10009L);
        BizException resetSelfEx = assertThrows(BizException.class, () -> userService.resetUserPassword(resetSelf));
        assertTrue(resetSelfEx.getMessage().contains("重置自身密码"));
    }

    @Test
    void shouldBlockLowPrivilegeAdminWithoutAssignRolePermFromTakingOverHigherCustomAdmin() {
        // 安全回归：不具备 sys:user:assign-role 的普通管理员尝试重置高权自定义管理员密码，必须被阻断（防接管提权）
        mockLoginUser(200L, Set.of("dept_helper"), Set.of("sys:user:reset-pwd"), false, Set.of(101L), false);

        SysUser higherCustomAdmin = new SysUser();
        higherCustomAdmin.setId(300L);
        higherCustomAdmin.setUserAccount("platform_ops");
        higherCustomAdmin.setDeptId(101L);
        when(userMapper.selectById(300L)).thenReturn(higherCustomAdmin);
        when(roleMapper.selectOne(any())).thenReturn(null);
        when(userRoleMapper.selectList(any())).thenReturn(List.of(new SysUserRole(300L, 30099L, null)));

        SysRole higherCustomRole = new SysRole();
        higherCustomRole.setId(30099L);
        higherCustomRole.setRoleCode("custom_platform_ops");
        higherCustomRole.setRoleName("平台高权运维");
        higherCustomRole.setBuiltinFlag(0);
        higherCustomRole.setDataScope(1);
        when(roleMapper.selectList(any())).thenReturn(List.of(higherCustomRole));
        doThrow(new BizException("权限不足：角色 [平台高权运维] 包含您未拥有的功能权限 [sys:config:update]"))
                .when(rolePermService).assertRoleAssignableToUser(eq(higherCustomRole), any(LoginUser.class));

        UserResetPwdDTO resetDto = new UserResetPwdDTO();
        resetDto.setUserId(300L);
        BizException ex = assertThrows(BizException.class, () -> userService.resetUserPassword(resetDto));
        assertTrue(ex.getMessage().contains("sys:config:update"));
        verify(userMapper, never()).update(any(), any());
    }

    @Test
    void shouldReturnCorrectDeleteErrorMessageForBuiltinAdmin() {
        LoginUser builtinAdmin = new LoginUser();
        builtinAdmin.setUserId(10001L);
        builtinAdmin.setUserAccount("admin");
        builtinAdmin.setRoleCodes(Set.of(LoginUser.SUPER_ADMIN_ROLE));
        builtinAdmin.setDataScopeAll(true);
        SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        builtinAdmin, null, Collections.emptyList()));

        SysUser adminEntity = new SysUser();
        adminEntity.setId(10001L);
        adminEntity.setUserAccount("admin");
        when(userMapper.selectById(10001L)).thenReturn(adminEntity);

        BizException ex = assertThrows(BizException.class, () -> userService.deleteUser(10001L));
        assertTrue(ex.getMessage().contains("不可删除"));
        verify(userMapper, never()).deleteById(10001L);
    }

    @Test
    void shouldBlockDeletingOrDisablingAnyBuiltinTriSeparationAccount() {
        mockLoginUser(10001L, Set.of(LoginUser.SUPER_ADMIN_ROLE), true, Collections.emptySet());
        for (String acct : List.of("sysadmin", "secadmin", "audadmin")) {
            SysUser u = new SysUser();
            u.setId(10002L);
            u.setUserAccount(acct);
            u.setDeptId(100L);
            u.setStatusFlag(1);
            when(userMapper.selectById(10002L)).thenReturn(u);

            BizException delEx = assertThrows(BizException.class, () -> userService.deleteUser(10002L));
            assertTrue(delEx.getMessage().contains("不可删除"));
        }

        // 禁止停用三员内置账号
        SysUser sysAdminUser = new SysUser();
        sysAdminUser.setId(10002L);
        sysAdminUser.setUserAccount("sysadmin");
        sysAdminUser.setDeptId(100L);
        sysAdminUser.setStatusFlag(1);
        when(userMapper.selectById(10002L)).thenReturn(sysAdminUser);
        when(roleMapper.selectOne(any())).thenReturn(null);
        when(userRoleMapper.selectList(any())).thenReturn(List.of(new SysUserRole(10002L, 20002L, null)));

        UserSaveDTO disableDto = new UserSaveDTO();
        disableDto.setId(10002L);
        disableDto.setUserAccount("sysadmin");
        disableDto.setUserName("系统管理员");
        disableDto.setDeptId(100L);
        disableDto.setStatusFlag(0);
        disableDto.setRoleIds(List.of(20002L));
        BizException disableEx = assertThrows(BizException.class, () -> userService.saveUser(disableDto));
        assertTrue(disableEx.getMessage().contains("不允许停用"));
    }

    @Test
    void shouldControlRoleAssignmentByPermCodeAndAllowFlexibleRoleCombination() {
        when(deptService.findDeptById(100L)).thenReturn(enabledDept(100L, "平台总部"));
        when(roleMapper.selectOne(any())).thenReturn(null);
        when(configService.getValue(SysConfigService.KEY_PWD_DEFAULT_INIT, "Trust@14723"))
                .thenReturn("Trust@14723");

        // 1. 缺少 sys:user:assign-role 权限时，新建用户不可直接分配角色，但允许留空角色新建
        mockLoginUser(10002L, Set.of(LoginUser.SYS_ADMIN_ROLE), Set.of("sys:user:create", "sys:user:update"), true, Collections.emptySet(), false);
        UserSaveDTO noPermAssignDto = new UserSaveDTO();
        noPermAssignDto.setUserAccount("normal_u1");
        noPermAssignDto.setUserName("普通用户");
        noPermAssignDto.setDeptId(100L);
        noPermAssignDto.setUseDefaultPassword(true);
        noPermAssignDto.setRoleIds(List.of(30001L));
        BizException noPermEx = assertThrows(BizException.class, () -> userService.saveUser(noPermAssignDto));
        assertTrue(noPermEx.getMessage().contains(SysUserService.PERM_ASSIGN_ROLE));

        noPermAssignDto.setRoleIds(Collections.emptyList());
        assertDoesNotThrow(() -> userService.saveUser(noPermAssignDto));

        // 2. 拥有 sys:user:assign-role 的管理员可自由组合角色（不再硬拦截三员角色互斥），且拦截新增停用角色
        mockLoginUser(10001L, Set.of(LoginUser.SUPER_ADMIN_ROLE), Set.of(LoginUser.ALL_PERMISSION_WILDCARD), true, Collections.emptySet(), false);
        SysRole rSys = new SysRole();
        rSys.setId(20002L);
        rSys.setRoleCode(LoginUser.SYS_ADMIN_ROLE);
        rSys.setStatusFlag(1);
        SysRole rSec = new SysRole();
        rSec.setId(20003L);
        rSec.setRoleCode(LoginUser.SEC_ADMIN_ROLE);
        rSec.setStatusFlag(1);
        when(roleMapper.selectList(any())).thenReturn(List.of(rSys, rSec));

        UserSaveDTO comboDto = new UserSaveDTO();
        comboDto.setUserAccount("combo_admin");
        comboDto.setUserName("复合管理员");
        comboDto.setDeptId(100L);
        comboDto.setUseDefaultPassword(true);
        comboDto.setRoleIds(List.of(20002L, 20003L));
        assertDoesNotThrow(() -> userService.saveUser(comboDto));

        SysRole disabledRole = new SysRole();
        disabledRole.setId(30099L);
        disabledRole.setRoleName("已停用角色");
        disabledRole.setStatusFlag(0);
        when(roleMapper.selectList(any())).thenReturn(List.of(disabledRole));

        UserSaveDTO disabledRoleDto = new UserSaveDTO();
        disabledRoleDto.setUserAccount("bad_role_user");
        disabledRoleDto.setUserName("停用角色测试");
        disabledRoleDto.setDeptId(100L);
        disabledRoleDto.setUseDefaultPassword(true);
        disabledRoleDto.setRoleIds(List.of(30099L));
        BizException disabledRoleEx = assertThrows(BizException.class, () -> userService.saveUser(disabledRoleDto));
        assertTrue(disabledRoleEx.getMessage().contains("已停用"));
    }

    @Test
    void shouldSyncRedisSessionUserNameOnUpdateMyProfile() {
        LoginUser session = new LoginUser();
        session.setUserId(10001L);
        session.setUserAccount("admin");
        session.setRoleCodes(Set.of(LoginUser.SUPER_ADMIN_ROLE));
        session.setDataScopeAll(true);
        session.setTokenId("my-session-digest");
        session.setUserName("旧姓名");
        SecurityContextHolder.getContext().setAuthentication(
                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                        session, null, Collections.emptyList()));

        SysUser dbUser = new SysUser();
        dbUser.setId(10001L);
        dbUser.setUserAccount("admin");
        dbUser.setUserName("旧姓名");
        when(userMapper.selectById(10001L)).thenReturn(dbUser);

        ProfileUpdateDTO dto = new ProfileUpdateDTO();
        dto.setUserName("  新管理员姓名  ");
        dto.setEmailAddress("ADMIN@Example.com");

        userService.updateMyProfile(10001L, dto);

        assertEquals("新管理员姓名", dbUser.getUserName());
        assertEquals("admin@example.com", dbUser.getEmailAddress());
        assertEquals("新管理员姓名", session.getUserName());
        verify(tokenSessionManager).updateSessionUser(session);
    }

    @Test
    void shouldEnforceBalancedPasswordComplexityWithAccountContext() {
        assertDoesNotThrow(() -> SysUserService.validatePasswordComplexity("Ops@2026", "zhangsan"));
        BizException noUpperEx = assertThrows(BizException.class,
                () -> SysUserService.validatePasswordComplexity("ops@2026", "zhangsan"));
        assertTrue(noUpperEx.getMessage().contains("大写字母"));

        BizException acctEx = assertThrows(BizException.class,
                () -> SysUserService.validatePasswordComplexity("MyZhangSan@29", "zhangsan"));
        assertTrue(acctEx.getMessage().contains("登录账号"));
    }
}
