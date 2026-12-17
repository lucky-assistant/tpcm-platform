package com.acjs.tpcm.system.domain.vo;

/**
 * 自动扫描到的开放接口（@OpenApiAuth）目录项，供第三方凭证管理页可视化勾选
 */
public record OpenApiScopeVO(String permCode, String httpMethod, String path, String desc) {
}
