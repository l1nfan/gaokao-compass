package com.linfan.gaokao.recommend.dto;

/**
 * 录取概率评估请求（模块7）。
 */
public class ProbabilityRequest {

    /** 考生省份，如 广东 */
    private String province;
    /** 科类，如 物理类 */
    private String category;
    /** 考生高考年份（预测该年录取概率，使用其前三年历史数据） */
    private Integer examYear;
    /** 考生分数（与 rank 二选一，优先 rank） */
    private Integer score;
    /** 考生全省位次 */
    private Integer rank;
    /** 目标院校 */
    private String schoolName;
    /** 目标专业 */
    private String majorName;
    private String majorCode;
    private String enrollType;
    private String majorNote;
    @jakarta.validation.constraints.Size(max = 64, message = "选科组合过长")
    private String subjectChoice;
    private String majorGroup;
    private String schoolCode;
    private String batch;

    public String getProvince() {
        return province;
    }

    public void setProvince(String province) {
        this.province = province;
    }

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public Integer getExamYear() {
        return examYear;
    }

    public void setExamYear(Integer examYear) {
        this.examYear = examYear;
    }

    public Integer getScore() {
        return score;
    }

    public void setScore(Integer score) {
        this.score = score;
    }

    public Integer getRank() {
        return rank;
    }

    public void setRank(Integer rank) {
        this.rank = rank;
    }

    public String getSchoolName() {
        return schoolName;
    }

    public void setSchoolName(String schoolName) {
        this.schoolName = schoolName;
    }

    public String getMajorName() {
        return majorName;
    }

    public void setMajorName(String majorName) {
        this.majorName = majorName;
    }

    public String getMajorCode() { return majorCode; }
    public void setMajorCode(String majorCode) { this.majorCode = majorCode; }

    public String getEnrollType() { return enrollType; }
    public void setEnrollType(String enrollType) { this.enrollType = enrollType; }

    public String getMajorNote() { return majorNote; }
    public void setMajorNote(String majorNote) { this.majorNote = majorNote; }

    public String getSubjectChoice() { return subjectChoice; }
    public void setSubjectChoice(String subjectChoice) { this.subjectChoice = subjectChoice; }

    public String getMajorGroup() { return majorGroup; }
    public void setMajorGroup(String majorGroup) { this.majorGroup = majorGroup; }

    public String getSchoolCode() { return schoolCode; }
    public void setSchoolCode(String schoolCode) { this.schoolCode = schoolCode; }

    public String getBatch() { return batch; }
    public void setBatch(String batch) { this.batch = batch; }
}
