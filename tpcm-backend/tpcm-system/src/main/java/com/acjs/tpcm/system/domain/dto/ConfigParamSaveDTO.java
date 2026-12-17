package com.acjs.tpcm.system.domain.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 通用扩展系统参数新增/修改入参
 */
public class ConfigParamSaveDTO {
    private Long id;

    @NotBlank(message = "参数键名不能为空")
    @Size(max = 100, message = "参数键名不能超过100个字符")
    private String configKey;

    @NotBlank(message = "参数名称不能为空")
    @Size(max = 100, message = "参数名称不能超过100个字符")
    private String configName;

    @NotBlank(message = "参数值不能为空")
    @Size(max = 500, message = "参数值不能超过500个字符")
    private String configValue;

    @Size(max = 500, message = "备注不能超过500个字符")
    private String remarkText;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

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

    public String getRemarkText() {
        return remarkText;
    }

    public void setRemarkText(String remarkText) {
        this.remarkText = remarkText;
    }
}
