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
