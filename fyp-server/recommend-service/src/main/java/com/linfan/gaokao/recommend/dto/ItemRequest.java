package com.linfan.gaokao.recommend.dto;

import jakarta.validation.constraints.Size;

/**
 * 志愿项添加/更新请求。
 */
public class ItemRequest {

    @Size(max = 128, message = "院校名称过长")
    private String schoolName;
    @Size(max = 16, message = "院校代码过长")
    private String schoolCode;
    @Size(max = 128, message = "专业名称过长")
    private String majorName;
    @Size(max = 32, message = "专业组过长")
    private String majorGroup;
    @Size(max = 32, message = "批次过长")
    private String batch;
    @Size(max = 64, message = "选科要求过长")
    private String subjectRequirement;
    @Size(max = 255, message = "备注过长")
    private String remark;
    @Size(max = 32, message = "专业代码过长")
    private String majorCode;
    @Size(max = 64, message = "招生类型过长")
    private String enrollType;
    @Size(max = 512, message = "专业说明过长")
    private String majorNote;
    private PlanContext expectedPlan;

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

    public String getRemark() {
        return remark;
    }

    public void setRemark(String remark) {
        this.remark = remark;
    }

    public String getMajorCode() { return majorCode; }
    public void setMajorCode(String majorCode) { this.majorCode = majorCode; }

    public String getEnrollType() { return enrollType; }
    public void setEnrollType(String enrollType) { this.enrollType = enrollType; }

    public String getMajorNote() { return majorNote; }
    public void setMajorNote(String majorNote) { this.majorNote = majorNote; }

    public PlanContext getExpectedPlan() { return expectedPlan; }
    public void setExpectedPlan(PlanContext expectedPlan) { this.expectedPlan = expectedPlan; }
}
