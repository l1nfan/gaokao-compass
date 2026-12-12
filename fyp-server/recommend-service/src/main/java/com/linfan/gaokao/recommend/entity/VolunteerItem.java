package com.linfan.gaokao.recommend.entity;

import com.baomidou.mybatisplus.annotation.FieldStrategy;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

import java.math.BigDecimal;
import java.time.LocalDateTime;

/**
 * 志愿项（对应表 volunteer_item，模块6/7/9）。
 */
@TableName("volunteer_item")
public class VolunteerItem {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Long planId;
    /** 志愿顺序，从 1 开始 */
    private Integer sortOrder;
    private String schoolName;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String schoolCode;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String majorName;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String majorGroup;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String batch;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String subjectRequirement;
    /** 最近一次评估的录取概率 0~1 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private BigDecimal probability;
    /** 冲 / 稳 / 保 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String bucket;
    /** 预测录取门槛位次 */
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Integer predictedRank;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String remark;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String majorCode;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String enrollType;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String majorNote;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String eligibility;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String eligibilityNote;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Boolean referenceOnly;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String historyScope;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String evaluationReason;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Long getPlanId() {
        return planId;
    }

    public void setPlanId(Long planId) {
        this.planId = planId;
    }

    public Integer getSortOrder() {
        return sortOrder;
    }

    public void setSortOrder(Integer sortOrder) {
        this.sortOrder = sortOrder;
    }

    public String getSchoolName() {
        return schoolName;
    }

    public void setSchoolName(String schoolName) {
        this.schoolName = schoolName;
    }

    public String getSchoolCode() {
        return schoolCode;
    }

    public void setSchoolCode(String schoolCode) {
        this.schoolCode = schoolCode;
    }

    public String getMajorName() {
        return majorName;
    }

    public void setMajorName(String majorName) {
        this.majorName = majorName;
    }

    public String getMajorGroup() {
        return majorGroup;
    }

    public void setMajorGroup(String majorGroup) {
        this.majorGroup = majorGroup;
    }

    public String getBatch() {
        return batch;
    }

    public void setBatch(String batch) {
        this.batch = batch;
    }

    public String getSubjectRequirement() {
        return subjectRequirement;
    }

    public void setSubjectRequirement(String subjectRequirement) {
        this.subjectRequirement = subjectRequirement;
    }

    public BigDecimal getProbability() {
        return probability;
    }

    public void setProbability(BigDecimal probability) {
        this.probability = probability;
    }

    public String getBucket() {
        return bucket;
    }

    public void setBucket(String bucket) {
        this.bucket = bucket;
    }

    public Integer getPredictedRank() {
        return predictedRank;
    }

    public void setPredictedRank(Integer predictedRank) {
        this.predictedRank = predictedRank;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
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

    public String getMajorCode() { return majorCode; }
    public void setMajorCode(String majorCode) { this.majorCode = majorCode; }

    public String getEnrollType() { return enrollType; }
    public void setEnrollType(String enrollType) { this.enrollType = enrollType; }

    public String getMajorNote() { return majorNote; }
    public void setMajorNote(String majorNote) { this.majorNote = majorNote; }

    public String getEligibility() { return eligibility; }
    public void setEligibility(String eligibility) { this.eligibility = eligibility; }

    public String getEligibilityNote() { return eligibilityNote; }
    public void setEligibilityNote(String eligibilityNote) { this.eligibilityNote = eligibilityNote; }

    public Boolean getReferenceOnly() { return referenceOnly; }
    public void setReferenceOnly(Boolean referenceOnly) { this.referenceOnly = referenceOnly; }

    public String getHistoryScope() { return historyScope; }
    public void setHistoryScope(String historyScope) { this.historyScope = historyScope; }

    public String getEvaluationReason() { return evaluationReason; }
    public void setEvaluationReason(String evaluationReason) { this.evaluationReason = evaluationReason; }
}
