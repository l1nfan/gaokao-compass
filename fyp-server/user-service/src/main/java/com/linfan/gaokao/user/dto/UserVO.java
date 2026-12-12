package com.linfan.gaokao.user.dto;

/**
 * 登录用户信息（脱敏，不含密码）。
 */
public class UserVO {

    private Long id;
    private boolean mustChangePassword;
    public boolean isMustChangePassword() { return mustChangePassword; }
    public void setMustChangePassword(boolean required) { this.mustChangePassword = required; }

    private String username;
    private String role;
    private String email;
    /** 考生档案（仅考生角色有值） */
    private StudentProfileVO profile;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getEmail() {
        return email;
    }

    public void setEmail(String email) {
        this.email = email;
    }

    public StudentProfileVO getProfile() {
        return profile;
    }

    public void setProfile(StudentProfileVO profile) {
        this.profile = profile;
    }
}
