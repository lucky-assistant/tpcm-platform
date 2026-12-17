package com.acjs.tpcm.system.domain.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableName;
import com.acjs.tpcm.framework.orm.BaseEntity;

/**
 * 系统安全策略与参数配置表实体 (对应表 sys_config)
 */
@TableName("sys_config")
public class SysConfig extends BaseEntity {

    /** 参数唯一键名（归一化小写） */
    private String configKey;

    /** 参数中文名称 */
    private String configName;

    /** 参数配置值 */
    private String configValue;

    /** 参数分组（SECURITY / SYSTEM / CUSTOM） */
    private String configGroup;

    /** 系统内置标记（1-内置不可删，0-自定义） */
    private Integer builtinFlag;

    /** 备注说明 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remarkText;

    public String getConfigKey() {
        return configKey;
    }

    public void setConfigKey(String configKey) {
        this.configKey = configKey;
    }

    public String getConfigName() {
        return configName;
    }

    public void setConfigName(String configName) {
        this.configName = configName;
    }

    public String getConfigValue() {
        return configValue;
    }

    public void setConfigValue(String configValue) {
        this.configValue = configValue;
    }

    public String getConfigGroup() {
        return configGroup;
    }

    public void setConfigGroup(String configGroup) {
        this.configGroup = configGroup;
    }

    public Integer getBuiltinFlag() {
        return builtinFlag;
    }

    public void setBuiltinFlag(Integer builtinFlag) {
        this.builtinFlag = builtinFlag;
    }

    public String getRemarkText() {
        return remarkText;
    }

    public void setRemarkText(String remarkText) {
        this.remarkText = remarkText;
    }
}
