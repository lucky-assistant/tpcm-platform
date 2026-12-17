package com.acjs.tpcm.system.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.acjs.tpcm.framework.orm.BaseEntity;

import java.time.LocalDateTime;

/**
 * 系统用户表实体 (对应表 sys_user)
 * <p>
 * 明确区分 {@code userAccount}（唯一登录账号，如 admin）与 {@code userName}（真实姓名/显示名称，如 超级管理员）。
 * 逻辑删除采用单列 {@code deletedId}（0=未删，删除时写入自身 id）。
 * </p>
 */
@TableName("sys_user")
public class SysUser extends BaseEntity {

    /** 所属部门ID */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long deptId;

    /** 唯一登录账号（归一化小写） */
    private String userAccount;

    /** 用户真实姓名或界面显示名称 */
    private String userName;

    /** 口令派生哈希值（如 $pbkdf2-sm3$200000$&lt;hex&gt;） */
    private String passwordHash;

    /** 每用户独立随机盐值 */
    private String passwordSalt;

    /** 联系电话号码 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String phoneNumber;

    /** 电子邮箱地址 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String emailAddress;

    /** 用户头像访问路径 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String avatarUrl;

    /** 账号状态（1-正常启用，0-停用封禁） */
    private Integer statusFlag;

    /** 密码连续输入错误累计次数 */
    private Integer pwdErrorCount;

    /** 触发错误锁定后的自动解锁截止时间 */
    private LocalDateTime lockExpireTime;

    /** 最后一次修改密码时间 */
    private LocalDateTime pwdUpdateTime;

    /** 强制改密标记（1-需强制改密，0-正常） */
    private Integer pwdResetFlag;

    /** 最近一次登录客户端 IP */
    private String lastLoginIp;

    /** 最近一次登录时间 */
    private LocalDateTime lastLoginTime;

    /** 备注说明 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remarkText;

    /** 逻辑删除标识（0-未删除，删除时写入自身主键 ID） */
    @TableLogic(value = "0", delval = "id")
    private Long deletedId;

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

    public String getPasswordHash() {
        return passwordHash;
    }

    public void setPasswordHash(String passwordHash) {
        this.passwordHash = passwordHash;
    }

    public String getPasswordSalt() {
        return passwordSalt;
    }

    public void setPasswordSalt(String passwordSalt) {
        this.passwordSalt = passwordSalt;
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

    public Integer getStatusFlag() {
        return statusFlag;
    }

    public void setStatusFlag(Integer statusFlag) {
        this.statusFlag = statusFlag;
    }

    public Integer getPwdErrorCount() {
        return pwdErrorCount;
    }

    public void setPwdErrorCount(Integer pwdErrorCount) {
        this.pwdErrorCount = pwdErrorCount;
    }

    public LocalDateTime getLockExpireTime() {
        return lockExpireTime;
    }

    public void setLockExpireTime(LocalDateTime lockExpireTime) {
        this.lockExpireTime = lockExpireTime;
    }

    public LocalDateTime getPwdUpdateTime() {
        return pwdUpdateTime;
    }

    public void setPwdUpdateTime(LocalDateTime pwdUpdateTime) {
        this.pwdUpdateTime = pwdUpdateTime;
    }

    public Integer getPwdResetFlag() {
        return pwdResetFlag;
    }

    public void setPwdResetFlag(Integer pwdResetFlag) {
        this.pwdResetFlag = pwdResetFlag;
    }

    public String getLastLoginIp() {
        return lastLoginIp;
    }

    public void setLastLoginIp(String lastLoginIp) {
        this.lastLoginIp = lastLoginIp;
    }

    public LocalDateTime getLastLoginTime() {
        return lastLoginTime;
    }

    public void setLastLoginTime(LocalDateTime lastLoginTime) {
        this.lastLoginTime = lastLoginTime;
    }

    public String getRemarkText() {
        return remarkText;
    }

    public void setRemarkText(String remarkText) {
        this.remarkText = remarkText;
    }

    public Long getDeletedId() {
        return deletedId;
    }

    public void setDeletedId(Long deletedId) {
        this.deletedId = deletedId;
    }
}
