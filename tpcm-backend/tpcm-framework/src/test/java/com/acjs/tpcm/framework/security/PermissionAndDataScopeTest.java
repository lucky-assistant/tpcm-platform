package com.acjs.tpcm.framework.security;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.acjs.tpcm.framework.security.manager.DataScopeHelper;
import com.acjs.tpcm.framework.security.manager.PermissionChecker;
import com.acjs.tpcm.framework.security.model.LoginUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Collections;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 默认拒绝（Fail-Closed）数据权限与接口鉴权回归测试
 */
class PermissionAndDataScopeTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void loginUserShouldDefaultDataScopeAllToFalse() {
        LoginUser user = new LoginUser();
        assertFalse(user.isDataScopeAll(), "未显式授权时默认禁止开放全量数据权限");
    }

    @Test
    void dataScopeHelperShouldFailClosedWhenUnauthenticated() {
        SecurityContextHolder.clearContext();
        LambdaQueryWrapper<DummyEntity> wrapper = new LambdaQueryWrapper<>();
        DataScopeHelper.apply(wrapper, DummyEntity::getDeptId, DummyEntity::getUserId);
        assertTrue(wrapper.getSqlSegment().contains("1 = 0"), "无登录上下文时必须追加 1 = 0 拒绝越权查询");
    }

    @Test
    void dataScopeHelperShouldFailClosedWhenNoDeptAndNotSelfOnly() {
        LoginUser noScopeUser = new LoginUser();
        noScopeUser.setUserId(88L);
        noScopeUser.setDataScopeAll(false);
        noScopeUser.setDataScopeSelfOnly(false);
        noScopeUser.setDataScopeDeptIds(Collections.emptySet());
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(noScopeUser, null, Collections.emptyList()));

        LambdaQueryWrapper<DummyEntity> wrapper = new LambdaQueryWrapper<>();
        DataScopeHelper.apply(wrapper, DummyEntity::getDeptId, DummyEntity::getUserId);
        assertTrue(wrapper.getSqlSegment().contains("1 = 0"), "既无部门范围又非仅本人范围时必须默认拒绝");
    }

    @Test
    void loginUserShouldDistinguishGenesisAndCustomSuperAdminStrictly() {
        LoginUser genesis = new LoginUser();
        genesis.setUserAccount("admin");
        genesis.setRoleCodes(Set.of(LoginUser.SUPER_ADMIN_ROLE));
        assertTrue(genesis.isSuperAdmin());
        assertTrue(genesis.isBuiltinSuperAdmin());
        assertFalse(genesis.isCustomSuperAdmin());

        LoginUser customSuper = new LoginUser();
        customSuper.setUserAccount("ops_super");
        customSuper.setRoleCodes(Set.of(LoginUser.SUPER_ADMIN_ROLE));
        assertTrue(customSuper.isSuperAdmin());
        assertFalse(customSuper.isBuiltinSuperAdmin());
        assertTrue(customSuper.isCustomSuperAdmin());

        // 账号名为 admin 但未持有 super_admin 角色时不得误判为创世超管
        LoginUser forgedAdminName = new LoginUser();
        forgedAdminName.setUserAccount("admin");
        forgedAdminName.setRoleCodes(Set.of(LoginUser.SYS_ADMIN_ROLE));
        assertFalse(forgedAdminName.isSuperAdmin());
        assertFalse(forgedAdminName.isBuiltinSuperAdmin());
        assertFalse(forgedAdminName.isCustomSuperAdmin());

        // 专职安全授权官判定：内置 sec_admin 或拥有全套授权核心权限的自定义角色均命中；缺任一核心权限的普通管理员不命中
        LoginUser builtinSec = new LoginUser();
        builtinSec.setUserAccount("secadmin");
        builtinSec.setRoleCodes(Set.of(LoginUser.SEC_ADMIN_ROLE));
        assertTrue(builtinSec.isSecurityGrantAdmin());

        LoginUser customSec = new LoginUser();
        customSec.setUserAccount("branch_sec");
        customSec.setRoleCodes(Set.of("branch_sec_admin"));
        customSec.setPermCodes(LoginUser.SECURITY_GRANT_CORE_PERMS);
        assertTrue(customSec.isSecurityGrantAdmin());

        LoginUser partialMgr = new LoginUser();
        partialMgr.setUserAccount("partial_mgr");
        partialMgr.setRoleCodes(Set.of("ops_manager"));
        partialMgr.setPermCodes(Set.of("sys:role:view", "sys:role:grant"));
        assertFalse(partialMgr.isSecurityGrantAdmin());
    }

    @Test
    void permissionCheckerShouldFailClosedWhenUnauthenticatedOrBlankPerm() {
        PermissionChecker checker = new PermissionChecker();

        SecurityContextHolder.clearContext();
        assertFalse(checker.has("sys:user:view"));
        assertFalse(checker.has(""));
        assertFalse(checker.hasAny("sys:user:view", "sys:role:view"));
        assertFalse(checker.hasAny());

        LoginUser normalUser = new LoginUser();
        normalUser.setUserId(2L);
        normalUser.setRoleCodes(Set.of("ops_manager"));
        normalUser.setPermCodes(Set.of("sys:user:view"));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(normalUser, null, Collections.emptyList()));

        assertTrue(checker.has("sys:user:view"));
        assertFalse(checker.has("sys:user:delete"));
        assertFalse(checker.has("   "));
        assertFalse(checker.hasAny());
        assertTrue(checker.hasAny("sys:user:delete", "sys:user:view"));
    }

    static class DummyEntity {
        private Long deptId;
        private Long userId;

        public Long getDeptId() {
            return deptId;
        }

        public Long getUserId() {
            return userId;
        }
    }
}
