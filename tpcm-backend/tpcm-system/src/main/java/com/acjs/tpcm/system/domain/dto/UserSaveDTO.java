package com.acjs.tpcm.system.domain.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 系统用户新增/修改入参
 */
public class UserSaveDTO {
    private Long id;

    @NotNull(message = "请选择所属部门")
    private Long deptId;

    @NotBlank(message = "登录账号不能为空")
    @Pattern(regexp = "^[a-zA-Z][a-zA-Z0-9_.-]{2,31}$", message = "登录账号需以字母开头，3~32位字母、数字、下划线、短横线或点号")
    private String userAccount;

    @NotBlank(message = "用户姓名不能为空")
    @Size(max = 64, message = "用户姓名不能超过64个字符")
    private String userName;

    /** 新增用户时经 SM2 加密传输的自定义初始密码；当 useDefaultPassword=true 或修改用户时可留空 */
    private String passwordCipher;

    /** 新增用户时是否使用系统参数配置的默认初始密码（首次登录同样强制改密） */
    private Boolean useDefaultPassword = false;

    @Size(max = 32, message = "手机号长度不能超过32个字符")
    private String phoneNumber;
    @Size(max = 100, message = "邮箱长度不能超过100个字符")
    private String emailAddress;
    @Min(value = 0, message = "状态值只能为 0 或 1")
    @Max(value = 1, message = "状态值只能为 0 或 1")
    private Integer statusFlag = 1;
    @Size(max = 500, message = "备注长度不能超过500个字符")
    private String remarkText;
    private List<Long> roleIds;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getDeptId() {
        return deptId;
    }

    public void setDeptId(Long deptId) {
        this.deptId = deptId;
    }

    public String getUserAccount() {
        return userAccount;
    }

    public void setUserAccount(String userAccount) {
        this.userAccount = userAccount;
    }

    public String getUserName() {
        return userName;
    }

    public void setUserName(String userName) {
        this.userName = userName;
    }

    public String getPasswordCipher() {
        return passwordCipher;
    }

    public void setPasswordCipher(String passwordCipher) {
        this.passwordCipher = passwordCipher;
    }

    public Boolean getUseDefaultPassword() {
        return useDefaultPassword;
    }

    public void setUseDefaultPassword(Boolean useDefaultPassword) {
        this.useDefaultPassword = useDefaultPassword;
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

    public Integer getStatusFlag() {
        return statusFlag;
    }

    public void setStatusFlag(Integer statusFlag) {
        this.statusFlag = statusFlag;
    }

    public String getRemarkText() {
        return remarkText;
    }

    public void setRemarkText(String remarkText) {
        this.remarkText = remarkText;
    }

    public List<Long> getRoleIds() {
        return roleIds;
    }

    public void setRoleIds(List<Long> roleIds) {
        this.roleIds = roleIds;
    }
}
