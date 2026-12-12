package com.linfan.gaokao.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * 邮箱验证码请求：注册和找回密码共用。
 */
public class EmailCodeRequest extends EmailRequest {

    /** REGISTER：注册；RESET：找回密码 */
    @NotBlank(message = "验证码场景不能为空")
    @Pattern(regexp = "^(REGISTER|RESET)$", message = "验证码场景不合法")
    private String scene;

    public String getScene() {
        return scene;
    }

    public void setScene(String scene) {
        this.scene = scene;
    }
}
