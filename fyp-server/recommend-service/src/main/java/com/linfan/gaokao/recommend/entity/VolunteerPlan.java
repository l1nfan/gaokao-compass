package com.linfan.gaokao.recommend.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.time.LocalDateTime;

/**
 * 志愿方案（对应表 volunteer_plan，模块6/7/9）。
 */
@TableName("volunteer_plan")
public class VolunteerPlan {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long userId;
    private String name;
    private String province;
    private Integer examYear;
    private String category;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer score;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer rankNo;
    /** DRAFT 草稿 / CONFIRMED 已确认（仅考生可确认） */
    private String status;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
    /** 只读分享码（为空表示未分享） */
    private String shareCode;
    private LocalDateTime shareCreatedAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String subjectChoice;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Long studentUserId;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String modelVersion;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String dataVersion;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private LocalDateTime evaluatedAt;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getProvince() {
        return province;
    }

    public void setProvince(String province) {
        this.province = province;
    }

    public Integer getExamYear() {
        return examYear;
    }

    public void setExamYear(Integer examYear) {
        this.examYear = examYear;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public Integer getScore() {
        return score;
    }

    public void setScore(Integer score) {
        this.score = score;
    }

    public Integer getRankNo() {
        return rankNo;
    }

    public void setRankNo(Integer rankNo) {
        this.rankNo = rankNo;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public String getShareCode() {
        return shareCode;
    }

    public void setShareCode(String shareCode) {
        this.shareCode = shareCode;
    }

    public LocalDateTime getShareCreatedAt() {
        return shareCreatedAt;
    }

    public void setShareCreatedAt(LocalDateTime shareCreatedAt) {
        this.shareCreatedAt = shareCreatedAt;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }

    public String getSubjectChoice() { return subjectChoice; }
    public void setSubjectChoice(String subjectChoice) { this.subjectChoice = subjectChoice; }

    public Long getStudentUserId() { return studentUserId; }
    public void setStudentUserId(Long studentUserId) { this.studentUserId = studentUserId; }

    public String getModelVersion() { return modelVersion; }
    public void setModelVersion(String modelVersion) { this.modelVersion = modelVersion; }

    public String getDataVersion() { return dataVersion; }
    public void setDataVersion(String dataVersion) { this.dataVersion = dataVersion; }

    public LocalDateTime getEvaluatedAt() { return evaluatedAt; }
    public void setEvaluatedAt(LocalDateTime evaluatedAt) { this.evaluatedAt = evaluatedAt; }
}
