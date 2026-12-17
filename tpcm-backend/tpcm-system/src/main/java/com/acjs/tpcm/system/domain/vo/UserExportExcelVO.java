package com.acjs.tpcm.system.domain.vo;

import cn.idev.excel.annotation.ExcelProperty;

/**
 * 用户列表流式 Excel 导出模型
 */
public class UserExportExcelVO {
    @ExcelProperty("登录账号")
    private String userAccount;

    @ExcelProperty("用户姓名")
    private String userName;

    @ExcelProperty("所属部门")
    private String deptName;

    @ExcelProperty("所属角色")
    private String roleNamesStr;

    @ExcelProperty("联系电话")
    private String phoneNumber;

    @ExcelProperty("电子邮箱")
    private String emailAddress;

    @ExcelProperty("账号状态")
    private String statusLabel;

    @ExcelProperty("最后登录IP")
    private String lastLoginIp;

    @ExcelProperty("创建时间")
    private String createTimeStr;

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

    public String getDeptName() {
        return deptName;
    }

    public void setDeptName(String deptName) {
        this.deptName = deptName;
    }

    public String getRoleNamesStr() {
        return roleNamesStr;
    }

    public void setRoleNamesStr(String roleNamesStr) {
        this.roleNamesStr = roleNamesStr;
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

    public String getStatusLabel() {
        return statusLabel;
    }

    public void setStatusLabel(String statusLabel) {
        this.statusLabel = statusLabel;
    }

    public String getLastLoginIp() {
        return lastLoginIp;
    }

    public void setLastLoginIp(String lastLoginIp) {
        this.lastLoginIp = lastLoginIp;
    }

    public String getCreateTimeStr() {
        return createTimeStr;
    }

    public void setCreateTimeStr(String createTimeStr) {
        this.createTimeStr = createTimeStr;
    }
}
