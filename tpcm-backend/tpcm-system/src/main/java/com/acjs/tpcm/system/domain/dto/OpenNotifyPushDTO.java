package com.acjs.tpcm.system.domain.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 第三方写入功能示例 DTO：带外部业务唯一单号的幂等通知/同步请求
 */
public class OpenNotifyPushDTO {
    @NotBlank(message = "外部业务唯一单号 externalBizId 不能为空（用于防超时重试幂等）")
    private String externalBizId;

    @NotBlank(message = "通知标题不能为空")
    private String title;

    @NotBlank(message = "通知内容不能为空")
    private String content;

    private String level = "info";

    public String getExternalBizId() {
        return externalBizId;
    }

    public void setExternalBizId(String externalBizId) {
        this.externalBizId = externalBizId;
    }

    public String getTitle() {
        return title;
    }

    public void setTitle(String title) {
        this.title = title;
    }

    public String getContent() {
        return content;
    }

    public void setContent(String content) {
        this.content = content;
    }

    public String getLevel() {
        return level;
    }

    public void setLevel(String level) {
        this.level = level;
    }
}
