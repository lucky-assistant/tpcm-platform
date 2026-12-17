package com.acjs.tpcm.system.domain.vo;

/**
 * 登录成功返回视图
 *
 * @param accessToken            本系统单 Token 访问凭证
 * @param expireMinutes          当前配置的无操作有效分钟数
 * @param passwordChangeRequired 是否需要立即强制修改密码（首次登录/重置后/密码超出周期时为 true）
 * @param passwordExpireWarnDays 若距离密码过期不足预警天数，返回剩余天数供前端弹出右下角黄色预警（否则为 null）
 */
public record LoginResultVO(
        String accessToken,
        int expireMinutes,
        boolean passwordChangeRequired,
        Long passwordExpireWarnDays
) {
}
