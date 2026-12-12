package com.linfan.gaokao.recommend.dto;

/**
 * 志愿智能推荐请求（模块8）。
 */
public class RecommendRequest {

    /** 考生省份（为空时取考生档案） */
    private String province;
    /** 科类（为空时取考生档案） */
    private String category;
    /** 高考年份 */
    private Integer examYear;
    /** 分数（为空时取考生档案） */
    private Integer score;
    /** 位次（为空时取考生档案） */
    private Integer rank;

    /* ---- 偏好 ---- */
    /** 专业倾向关键字 */
    private String majorKeyword;
    /** 院校关键字 */
    private String schoolKeyword;
    /** 地域偏好：院校所在省份 */
    private String schoolProvince;
    /** 批次 */
    private String batch;
    /** 选科要求（精确匹配该批次/年份的专业选科要求） */
    private String subjectRequirement;
    /** 是否 985（1 是 / null 不限） */
    private Integer is985;
    /** 是否 211（1 是 / null 不限） */
    private Integer is211;
    /** 是否排除中外合作/国际班等高收费项目 */
    private Boolean excludeSpecial;
    /** 每档返回数量 */
    private Integer limitPerLayer;
    @jakarta.validation.constraints.Size(max = 64, message = "选科组合过长")
    private String subjectChoice;
    private Long studentUserId;
    private Integer maxTuition;
    private Boolean usePreferences;
    private String enrollType;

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

    public String getMajorKeyword() {
        return majorKeyword;
    }

    public void setMajorKeyword(String majorKeyword) {
        this.majorKeyword = majorKeyword;
    }

    public String getSchoolKeyword() {
        return schoolKeyword;
    }

    public void setSchoolKeyword(String schoolKeyword) {
        this.schoolKeyword = schoolKeyword;
    }

    public String getSchoolProvince() {
        return schoolProvince;
    }

    public void setSchoolProvince(String schoolProvince) {
        this.schoolProvince = schoolProvince;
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

    public Integer getIs985() {
        return is985;
    }

    public void setIs985(Integer is985) {
        this.is985 = is985;
    }

    public Integer getIs211() {
        return is211;
    }

    public void setIs211(Integer is211) {
        this.is211 = is211;
    }

    public Boolean getExcludeSpecial() {
        return excludeSpecial;
    }

    public void setExcludeSpecial(Boolean excludeSpecial) {
        this.excludeSpecial = excludeSpecial;
    }

    public Integer getLimitPerLayer() {
        return limitPerLayer;
    }

    public void setLimitPerLayer(Integer limitPerLayer) {
        this.limitPerLayer = limitPerLayer;
    }

    public String getSubjectChoice() { return subjectChoice; }
    public void setSubjectChoice(String subjectChoice) { this.subjectChoice = subjectChoice; }

    public Long getStudentUserId() { return studentUserId; }
    public void setStudentUserId(Long studentUserId) { this.studentUserId = studentUserId; }

    public Integer getMaxTuition() { return maxTuition; }
    public void setMaxTuition(Integer maxTuition) { this.maxTuition = maxTuition; }

    public Boolean getUsePreferences() { return usePreferences; }
    public void setUsePreferences(Boolean usePreferences) { this.usePreferences = usePreferences; }

    public String getEnrollType() { return enrollType; }
    public void setEnrollType(String enrollType) { this.enrollType = enrollType; }
}
