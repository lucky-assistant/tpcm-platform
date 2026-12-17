package com.acjs.tpcm.system.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 个人基本资料修改入参
 */
public class ProfileUpdateDTO {
    @NotBlank(message = "用户姓名不能为空")
    @Size(max = 64, message = "用户姓名长度不能超过 64 个字符")
    private String userName;
    @Size(max = 32, message = "联系电话长度不能超过 32 个字符")
    private String phoneNumber;
    @Size(max = 128, message = "电子邮箱长度不能超过 128 个字符")
    private String emailAddress;
    @Size(max = 255, message = "头像地址长度不能超过 255 个字符")
    private String avatarUrl;

    public String getUserName() {
        return userName;
    }

    public void setUserName(String userName) {
        this.userName = userName;
    }

    public String getPhoneNumber() {
        return phoneNumber;
    }

    public void setPhoneNumber(String phoneNumber) {
        this.phoneNumber = phoneNumber;
    }

    public String getEmailAddress() {
        return emailAddress;
    }

    public void setEmailAddress(String emailAddress) {
        this.emailAddress = emailAddress;
    }

    public String getAvatarUrl() {
        return avatarUrl;
    }

    public void setAvatarUrl(String avatarUrl) {
        this.avatarUrl = avatarUrl;
    }
}
