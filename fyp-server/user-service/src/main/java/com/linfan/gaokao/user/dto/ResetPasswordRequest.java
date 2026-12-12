package com.linfan.gaokao.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 使用注册邮箱的验证码重置密码。
 */
public class ResetPasswordRequest extends EmailRequest {

    @NotBlank(message = "请输入邮箱验证码")
    @Pattern(regexp = "[0-9]{6}", message = "请输入 6 位邮箱验证码")
    private String code;

    @NotBlank(message = "新密码不能为空")
    @Size(min = 6, max = 32, message = "密码长度需在 6-32 位之间")
    private String newPassword;

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }

    public String getNewPassword() {
        return newPassword;
    }

    public void setNewPassword(String newPassword) {
        this.newPassword = newPassword;
    }
}
