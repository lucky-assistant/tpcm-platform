package com.acjs.tpcm.system.controller;

import com.acjs.tpcm.common.model.ApiResult;
import com.acjs.tpcm.common.utils.IpUtils;
import com.acjs.tpcm.framework.audit.AuditLog;
import com.acjs.tpcm.framework.security.annotation.AnonymousAccess;
import com.acjs.tpcm.framework.security.manager.SecurityContextUtils;
import com.acjs.tpcm.framework.security.manager.ServerCryptoService;
import com.acjs.tpcm.framework.web.annotation.RateLimit;
import com.acjs.tpcm.system.domain.dto.ChangePasswordDTO;
import com.acjs.tpcm.system.domain.dto.LoginRequestDTO;
import com.acjs.tpcm.system.domain.dto.ProfileUpdateDTO;
import com.acjs.tpcm.system.domain.vo.CaptchaVO;
import com.acjs.tpcm.system.domain.vo.CurrentUserInfoVO;
import com.acjs.tpcm.system.domain.vo.LoginResultVO;
import com.acjs.tpcm.system.service.AuthService;
import com.acjs.tpcm.system.service.SysUserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 认证登录、口令安全与个人资料控制器
 */
@RestController
@RequestMapping("/auth")
public class AuthController {

    private final AuthService authService;
    private final SysUserService userService;
    private final ServerCryptoService serverCryptoService;

    public AuthController(
            AuthService authService,
            SysUserService userService,
            ServerCryptoService serverCryptoService) {
        this.authService = authService;
        this.userService = userService;
        this.serverCryptoService = serverCryptoService;
    }

    @AnonymousAccess
    @RateLimit(maxRequests = 40, windowSeconds = 60)
    @GetMapping("/captcha")
    public ApiResult<CaptchaVO> getCaptcha() {
        return ApiResult.ok(authService.generateCaptcha());
    }

    @AnonymousAccess
    @GetMapping("/public-key")
    public ApiResult<String> getSm2PublicKey() {
        return ApiResult.ok(serverCryptoService.getSm2PublicKeyHex());
    }

    @AnonymousAccess
    @RateLimit(maxRequests = 20, windowSeconds = 60)
    @PostMapping("/login")
    public ApiResult<LoginResultVO> login(@Valid @RequestBody LoginRequestDTO dto, HttpServletRequest request) {
        String ip = IpUtils.extractClientIp(request::getHeader, request.getRemoteAddr());
        return ApiResult.ok(authService.login(dto, ip, request.getHeader("User-Agent")));
    }

    @GetMapping("/me")
    public ApiResult<CurrentUserInfoVO> getCurrentUser() {
        return ApiResult.ok(authService.getCurrentUserInfo());
    }

    @PostMapping("/logout")
    public ApiResult<Void> logout(HttpServletRequest request) {
        String ip = IpUtils.extractClientIp(request::getHeader, request.getRemoteAddr());
        authService.logout(ip, request.getHeader("User-Agent"));
        return ApiResult.ok();
    }

    @RateLimit(limitType = RateLimit.LimitType.USER, maxRequests = 10, windowSeconds = 60)
    @AuditLog(module = "个人中心", action = "UPDATE")
    @PostMapping("/change-password")
    public ApiResult<Void> changePassword(@Valid @RequestBody ChangePasswordDTO dto) {
        authService.changeMyPassword(dto);
        return ApiResult.ok();
    }

    @AuditLog(module = "个人中心", action = "UPDATE")
    @PutMapping("/profile")
    public ApiResult<Void> updateProfile(@Valid @RequestBody ProfileUpdateDTO dto) {
        userService.updateMyProfile(SecurityContextUtils.getCurrentUserId(), dto);
        return ApiResult.ok();
    }
}
