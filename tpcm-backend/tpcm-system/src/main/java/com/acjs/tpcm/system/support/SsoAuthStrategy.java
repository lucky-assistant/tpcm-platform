package com.acjs.tpcm.system.support;

/**
 * 单点登录（SSO 客户端接入）预留扩展策略接口
 * <p>
 * 详见《10-单点登录(SSO)集成与实现设计文档.md》：
 * 未来项目需对接甲方 OAuth2 / OIDC / CAS / 门户票据免登时，实现本接口换取 {@code userAccount} 后，
 * 直接复用 {@code AuthService.issueTokenForVerifiedUser(user, clientIp, userAgent, true)} 即可打通单点登录。
 * </p>
 */
public interface SsoAuthStrategy {

    String getProviderCode();

    String buildAuthorizeUrl(String targetRoute);

    String verifyAndExtractUserAccount(String codeOrTicket, String state);
}
