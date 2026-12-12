package com.linfan.gaokao.user.dto;

/**
 * 家长视角下的绑定考生摘要。
 */
public class BoundStudentVO {

    private Long studentUserId;
    private String username;
    private String relation;
    private ParentProfileVO profile;

    public Long getStudentUserId() {
        return studentUserId;
    }

    public void setStudentUserId(Long studentUserId) {
        this.studentUserId = studentUserId;
    }

    public String getUsername() {
        return username;
    }

    public void setUsername(String username) {
        this.username = username;
    }

    public String getRelation() {
        return relation;
    }

    public void setRelation(String relation) {
        this.relation = relation;
    }

    public ParentProfileVO getProfile() {
        return profile;
    }

    public void setProfile(ParentProfileVO profile) {
        this.profile = profile;
    }
}
