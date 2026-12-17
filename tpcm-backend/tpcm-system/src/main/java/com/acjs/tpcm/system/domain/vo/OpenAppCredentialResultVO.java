package com.acjs.tpcm.system.domain.vo;

/**
 * 创建或重置密钥时一次性返回完整明文 AppSecret 供管理员复制发给第三方
 */
public record OpenAppCredentialResultVO(Long id, String appName, String appKey, String plainAppSecret) {
}
