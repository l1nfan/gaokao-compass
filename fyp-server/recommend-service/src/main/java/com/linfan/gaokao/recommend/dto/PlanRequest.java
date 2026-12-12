package com.linfan.gaokao.recommend.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/**
 * 志愿方案创建/更新请求。
 */
public class PlanRequest {

    @Size(max = 64, message = "方案名称不能超过 64 个字符")
    private String name;
    @Size(max = 16, message = "省份长度不合法")
    private String province;
    @Min(value = 2022, message = "高考年份不合法")
    @Max(value = 2035, message = "高考年份不合法")
    private Integer examYear;
    @Size(max = 32, message = "科类长度不合法")
    private String category;
    @Min(value = 0, message = "分数不能小于 0")
    @Max(value = 900, message = "分数不能超过 900")
    private Integer score;
    @Min(value = 1, message = "位次应大于等于 1")
    @Max(value = 99999999, message = "位次超出范围")
    private Integer rankNo;
    @Size(max = 255, message = "备注不能超过 255 个字符")
    private String remark;
    // 更新时仅改名称应保留原成绩，显式传空成绩则应允许清空。
    private boolean gradesProvided;
    @Size(max = 64, message = "选科组合过长")
    private String subjectChoice;
    private Long studentUserId;
    @jakarta.validation.Valid
    private ItemRequest firstItem;

    public boolean hasGrades() {
        return gradesProvided;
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
        this.gradesProvided = true;
        this.score = score;
    }

    public Integer getRankNo() {
        return rankNo;
    }

    public void setRankNo(Integer rankNo) {
        this.gradesProvided = true;
        this.rankNo = rankNo;
    }

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public String getSubjectChoice() { return subjectChoice; }
    public void setSubjectChoice(String subjectChoice) { this.subjectChoice = subjectChoice; }

    public Long getStudentUserId() { return studentUserId; }
    public void setStudentUserId(Long studentUserId) { this.studentUserId = studentUserId; }

    public ItemRequest getFirstItem() { return firstItem; }
    public void setFirstItem(ItemRequest firstItem) { this.firstItem = firstItem; }
}
