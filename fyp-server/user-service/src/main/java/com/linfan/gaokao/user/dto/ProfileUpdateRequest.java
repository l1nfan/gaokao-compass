package com.linfan.gaokao.user.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/**
 * 考生档案更新请求（考生本人可写，家长只读）。
 */
public class ProfileUpdateRequest {

    @Size(max = 50, message = "姓名长度不能超过 50 个字符")
    private String realName;
    @Size(max = 16, message = "省份长度不合法")
    private String province;
    @Min(value = 2022, message = "高考年份不合法")
    @Max(value = 2035, message = "高考年份不合法")
    private Integer examYear;
    @Size(max = 32, message = "科类长度不合法")
    private String category;
    @Size(max = 64, message = "选考科目长度不能超过 64 个字符")
    private String subjectChoice;
    @Min(value = 0, message = "分数不能小于 0")
    @Max(value = 900, message = "分数不能超过 900")
    private Integer score;
    @Min(value = 1, message = "位次应大于等于 1")
    @Max(value = 99999999, message = "位次超出范围")
    private Integer rankNo;
    @Size(max = 32, message = "目标批次长度不合法")
    private String targetBatch;

    /* ===== 家庭偏好问卷（模块2.2/2.8） ===== */
    @Size(max = 255, message = "意向省份过多")
    private String preferredProvinces;
    @Size(max = 255, message = "意向专业过多")
    private String preferredMajors;
    @Size(max = 255, message = "意向城市过多")
    private String preferredCities;
    @Min(value = 0, message = "学费上限不能小于 0")
    @Max(value = 10000000, message = "学费上限超出范围")
    private Integer maxTuition;
    @Size(max = 255, message = "偏好备注不能超过 255 个字符")
    private String preferenceNote;

    // Jackson 仅在 JSON 包含该字段时调用 setter，显式传 null 表示清空。
    private boolean examYearProvided;
    private boolean scoreProvided;
    private boolean rankNoProvided;
    private boolean maxTuitionProvided;

    public boolean hasExamYear() { return examYearProvided; }
    public boolean hasScore() { return scoreProvided; }
    public boolean hasRankNo() { return rankNoProvided; }
    public boolean hasMaxTuition() { return maxTuitionProvided; }

    public String getRealName() {
        return realName;
    }

    public void setRealName(String realName) {
        this.realName = realName;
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
        examYearProvided = true;
        this.examYear = examYear;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getSubjectChoice() {
        return subjectChoice;
    }

    public void setSubjectChoice(String subjectChoice) {
        this.subjectChoice = subjectChoice;
    }

    public Integer getScore() {
        return score;
    }

    public void setScore(Integer score) {
        scoreProvided = true;
        this.score = score;
    }

    public Integer getRankNo() {
        return rankNo;
    }

    public void setRankNo(Integer rankNo) {
        rankNoProvided = true;
        this.rankNo = rankNo;
    }

    public String getTargetBatch() {
        return targetBatch;
    }

    public void setTargetBatch(String targetBatch) {
        this.targetBatch = targetBatch;
    }

    public String getPreferredProvinces() {
        return preferredProvinces;
    }

    public void setPreferredProvinces(String preferredProvinces) {
        this.preferredProvinces = preferredProvinces;
    }

    public String getPreferredMajors() {
        return preferredMajors;
    }

    public void setPreferredMajors(String preferredMajors) {
        this.preferredMajors = preferredMajors;
    }

    public String getPreferredCities() {
        return preferredCities;
    }

    public void setPreferredCities(String preferredCities) {
        this.preferredCities = preferredCities;
    }

    public Integer getMaxTuition() {
        return maxTuition;
    }

    public void setMaxTuition(Integer maxTuition) {
        maxTuitionProvided = true;
        this.maxTuition = maxTuition;
    }

    public String getPreferenceNote() {
        return preferenceNote;
    }

    public void setPreferenceNote(String preferenceNote) {
        this.preferenceNote = preferenceNote;
    }
}
