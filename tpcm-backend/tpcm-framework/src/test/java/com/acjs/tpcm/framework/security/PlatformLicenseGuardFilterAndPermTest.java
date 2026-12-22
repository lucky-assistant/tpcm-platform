package com.acjs.tpcm.framework.security;

import com.acjs.tpcm.common.enums.ResultCode;
import com.acjs.tpcm.framework.security.filter.TokenAuthenticationFilter;
import com.acjs.tpcm.framework.security.manager.AnonymousUrlRegistry;
import com.acjs.tpcm.framework.security.manager.PermissionChecker;
import com.acjs.tpcm.framework.security.manager.TokenSessionManager;
import com.acjs.tpcm.framework.security.model.LoginUser;
import com.acjs.tpcm.framework.security.spi.PlatformLicenseGuard;
import com.acjs.tpcm.framework.security.spi.PlatformLicenseGuard.LicenseState;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Collections;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 平台授权扩展接缝（TokenAuthenticationFilter 状态拦截 + PermissionChecker 模块级拦截）单元测试
 */
class PlatformLicenseGuardFilterAndPermTest {

    @AfterEach
    void tearDown() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void filterShouldAllowAllWhenGuardAbsentOrValid() throws Exception {
        TokenSessionManager sessionManager = mockSessionManager();
        AnonymousUrlRegistry anonRegistry = mock(AnonymousUrlRegistry.class);

        TokenAuthenticationFilter noGuardFilter = new TokenAuthenticationFilter(sessionManager, anonRegistry);
        MockHttpServletResponse res1 = invokeFilter(noGuardFilter, "POST", "/system/users");
        assertEquals(200, res1.getStatus());

        SecurityContextHolder.clearContext();
        PlatformLicenseGuard validGuard = new PlatformLicenseGuard() {
        };
        TokenAuthenticationFilter validGuardFilter = new TokenAuthenticationFilter(sessionManager, anonRegistry, validGuard);
        MockHttpServletResponse res2 = invokeFilter(validGuardFilter, "POST", "/system/users");
        assertEquals(200, res2.getStatus());
    }

    @Test
    void filterShouldBlockBusinessAndAllowWhitelistedPathsWhenLicenseInvalid() throws Exception {
        TokenSessionManager sessionManager = mockSessionManager();
        AnonymousUrlRegistry anonRegistry = mock(AnonymousUrlRegistry.class);
        PlatformLicenseGuard invalidGuard = new PlatformLicenseGuard() {
            @Override
            public LicenseState getLicenseState() {
                return LicenseState.INVALID;
            }

            @Override
            public boolean isPathAllowedWhenRestricted(String servletPath, String httpMethod) {
                return "/system/license/import".equals(servletPath) && "POST".equalsIgnoreCase(httpMethod);
            }
        };
        TokenAuthenticationFilter filter = new TokenAuthenticationFilter(sessionManager, anonRegistry, invalidGuard);

        MockHttpServletResponse blocked = invokeFilter(filter, "GET", "/system/users");
        assertEquals(403, blocked.getStatus());
        assertTrue(blocked.getContentAsString().contains(String.valueOf(ResultCode.LICENSE_INVALID.getCode())));

        for (String path : new String[]{"/auth/me", "/auth/logout", "/auth/public-key", "/sse/connect"}) {
            SecurityContextHolder.clearContext();
            MockHttpServletResponse allowed = invokeFilter(filter, "GET", path);
            assertEquals(200, allowed.getStatus(), "INVALID 态应放行基础路径: " + path);
        }

        SecurityContextHolder.clearContext();
        MockHttpServletResponse customAllowed = invokeFilter(filter, "POST", "/system/license/import");
        assertEquals(200, customAllowed.getStatus(), "INVALID 态应放行授权导入路径");
    }

    @Test
    void filterShouldAllowReadMethodsAndBlockWritesWhenLicenseReadOnly() throws Exception {
        TokenSessionManager sessionManager = mockSessionManager();
        AnonymousUrlRegistry anonRegistry = mock(AnonymousUrlRegistry.class);
        PlatformLicenseGuard readOnlyGuard = new PlatformLicenseGuard() {
            @Override
            public LicenseState getLicenseState() {
                return LicenseState.READ_ONLY;
            }

            @Override
            public boolean isPathAllowedWhenRestricted(String servletPath, String httpMethod) {
                return "/system/license/import".equals(servletPath);
            }
        };
        TokenAuthenticationFilter filter = new TokenAuthenticationFilter(sessionManager, anonRegistry, readOnlyGuard);

        for (String method : new String[]{"GET", "HEAD", "OPTIONS"}) {
            SecurityContextHolder.clearContext();
            MockHttpServletResponse res = invokeFilter(filter, method, "/system/users");
            assertEquals(200, res.getStatus(), "READ_ONLY 态应放行只读方法: " + method);
        }

        for (String method : new String[]{"POST", "PUT", "DELETE"}) {
            SecurityContextHolder.clearContext();
            MockHttpServletResponse res = invokeFilter(filter, method, "/system/users");
            assertEquals(403, res.getStatus(), "READ_ONLY 态应拦截写方法: " + method);
            assertTrue(res.getContentAsString().contains(String.valueOf(ResultCode.LICENSE_READ_ONLY.getCode())));
        }

        SecurityContextHolder.clearContext();
        MockHttpServletResponse importRes = invokeFilter(filter, "POST", "/system/license/import");
        assertEquals(200, importRes.getStatus());
    }

    @Test
    void permissionCheckerShouldBlockEvenSuperAdminWhenModuleNotLicensed() {
        LoginUser superAdmin = new LoginUser();
        superAdmin.setUserId(1L);
        superAdmin.setUserAccount("admin");
        superAdmin.setRoleCodes(Set.of(LoginUser.SUPER_ADMIN_ROLE));
        superAdmin.setPermCodes(Set.of(LoginUser.ALL_PERMISSION_WILDCARD));
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(superAdmin, null, Collections.emptyList()));

        // 无 PermLicenseChecker 时超管默认放行
        PermissionChecker noLicenseChecker = new PermissionChecker();
        assertTrue(noLicenseChecker.has("sys:audit:export"));
        assertTrue(noLicenseChecker.hasAny("sys:audit:export", "sys:audit:view"));

        // 有 PermLicenseChecker 且返回 false 时，即使 super_admin 也必须拒绝
        PermissionChecker gatedChecker = new PermissionChecker(perm -> !"sys:audit:export".equals(perm));
        assertFalse(gatedChecker.has("sys:audit:export"));
        assertFalse(gatedChecker.hasAny("sys:audit:export"));
        assertTrue(gatedChecker.hasAny("sys:audit:export", "sys:user:view"));
        assertTrue(gatedChecker.has("sys:user:view"));
    }

    private TokenSessionManager mockSessionManager() {
        TokenSessionManager manager = mock(TokenSessionManager.class);
        LoginUser loginUser = new LoginUser();
        loginUser.setUserId(100L);
        loginUser.setUserAccount("tester");
        loginUser.setPasswordChangeRequired(false);
        when(manager.getAndRefreshSession(anyString(), anyBoolean())).thenReturn(loginUser);
        return manager;
    }

    private MockHttpServletResponse invokeFilter(
            TokenAuthenticationFilter filter, String method, String servletPath) throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest(method, servletPath);
        request.setServletPath(servletPath);
        request.addHeader(HttpHeaders.AUTHORIZATION, "Bearer dummy-token");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request, response, chain);
        return response;
    }
}
