package com.linfan.gaokao.user.controller;

import com.linfan.gaokao.common.Result;
import com.linfan.gaokao.common.UserContext;
import com.linfan.gaokao.user.dto.ChangePasswordRequest;
import com.linfan.gaokao.user.dto.ChangeUsernameRequest;
import com.linfan.gaokao.user.dto.EmailCodeRequest;
import com.linfan.gaokao.user.dto.LoginRequest;
import com.linfan.gaokao.user.dto.LoginResponse;
import com.linfan.gaokao.user.dto.RegisterRequest;
import com.linfan.gaokao.user.dto.ResetPasswordRequest;
import com.linfan.gaokao.user.dto.UserVO;
import com.linfan.gaokao.user.service.AuthService;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * 认证接口：注册、登录、登出、当前用户、验证码与找回密码。
 */
@RestController
@RequestMapping("/api/user/auth")
public class AuthController {

    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/register")
    public Result<UserVO> register(@Valid @RequestBody RegisterRequest req) {
        return Result.ok(authService.register(req));
    }

    @PostMapping("/login")
    public Result<LoginResponse> login(@Valid @RequestBody LoginRequest req) {
        return Result.ok(authService.login(req));
    }

    /** 登出：删除 Redis 中的 token 白名单 */
    @PostMapping("/logout")
    public Result<Void> logout() {
        UserContext.LoginUser user = UserContext.get();
        authService.logout(user == null ? null : user.jti());
        return Result.ok();
    }

    @GetMapping("/me")
    public Result<UserVO> me() {
        return Result.ok(authService.currentUser(UserContext.getUserId()));
    }

    @PostMapping("/change-username")
    public Result<UserVO> changeUsername(@Valid @RequestBody ChangeUsernameRequest req) {
        return Result.ok(authService.changeUsername(UserContext.getUserId(), req.username()));
    }

    /** 发送邮箱验证码（注册 REGISTER / 找回密码 RESET），QQ 邮箱 SMTP 发送 */
    @PostMapping("/email-code")
    public Result<Map<String, Object>> emailCode(@Valid @RequestBody EmailCodeRequest req) {
        return Result.ok(authService.sendEmailCode(req));
    }

    @PostMapping("/reset-password")
    public Result<Void> resetPassword(@Valid @RequestBody ResetPasswordRequest req) {
        authService.resetPassword(req);
        return Result.ok();
    }

    /**
     * 登录后修改密码（需校验原密码）。
     */
    @PostMapping("/change-password")
    public Result<Void> changePassword(@Valid @RequestBody ChangePasswordRequest req) {
        authService.changePassword(UserContext.getUserId(), req);
        return Result.ok();
    }
}
