package com.acjs.tpcm.system.domain.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 个人修改密码请求入参（新旧密码均经国密 SM2 加密传输）
 */
public class ChangePasswordDTO {
    @NotBlank(message = "原密码密文不能为空")
    private String oldPasswordCipher;

    @NotBlank(message = "新密码密文不能为空")
    private String newPasswordCipher;

    public String getOldPasswordCipher() {
        return oldPasswordCipher;
    }

    public void setOldPasswordCipher(String oldPasswordCipher) {
        this.oldPasswordCipher = oldPasswordCipher;
    }

    public String getNewPasswordCipher() {
        return newPasswordCipher;
    }

    public void setNewPasswordCipher(String newPasswordCipher) {
        this.newPasswordCipher = newPasswordCipher;
    }
}
