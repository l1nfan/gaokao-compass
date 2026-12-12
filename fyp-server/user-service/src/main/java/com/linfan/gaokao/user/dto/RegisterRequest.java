package com.linfan.gaokao.user.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 注册请求。
 */
public class RegisterRequest extends EmailRequest {

    @NotBlank(message = "密码不能为空")
    @Size(min = 6, max = 32, message = "密码长度需在 6-32 位之间")
    private String password;

    /** 角色：STUDENT（考生）或 PARENT（家长），不传默认为考生 */
    @Pattern(regexp = "^(STUDENT|PARENT)$", message = "角色只能为 STUDENT 或 PARENT")
    private String role;

    @NotBlank(message = "请输入邮箱验证码")
    @Pattern(regexp = "[0-9]{6}", message = "请输入 6 位邮箱验证码")
    private String code;

    public String getPassword() {
        return password;
    }

    public void setPassword(String password) {
        this.password = password;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getCode() {
        return code;
    }

    public void setCode(String code) {
        this.code = code;
    }
}
