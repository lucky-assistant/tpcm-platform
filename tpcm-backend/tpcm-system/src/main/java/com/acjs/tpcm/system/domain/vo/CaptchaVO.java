package com.acjs.tpcm.system.domain.vo;

/**
 * 算术图形验证码返回视图（附带服务端 SM2 公钥与当前系统平台名称，供登录页实时渲染）
 */
public record CaptchaVO(String captchaKey, String imageBase64, String sm2PublicKey, String siteName) {
}
