package com.linfan.gaokao.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** 用户名仅用于展示，用户身份由当前登录会话确定。 */
public record ChangeUsernameRequest(
        @NotBlank(message = "用户名不能为空")
        @Pattern(regexp = "[\\u4e00-\\u9fffA-Za-z0-9_]{2,20}",
                message = "用户名需为 2-20 个汉字、英文字母、数字或下划线")
        String username) {

    public ChangeUsernameRequest {
        username = username == null ? null : username.strip();
    }
}
