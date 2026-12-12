package com.linfan.gaokao.user.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 登录请求。
 */
public class LoginRequest extends EmailRequest {

    @NotBlank(message = "密码不能为空")
    private String password;

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }
}
