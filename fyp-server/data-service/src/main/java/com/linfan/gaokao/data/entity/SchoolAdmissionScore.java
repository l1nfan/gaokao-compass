package com.linfan.gaokao.data.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;

/**
 * 院校（专业组）录取分数（对应表 school_admission_score）。
 */
@TableName("school_admission_score")
public class SchoolAdmissionScore {

    @TableId(type = IdType.AUTO)
    private Long id;
    private Integer examYear;
    private String schoolName;
    private String schoolCode;
    private String category;
    private String batch;
    private String enrollType;
    private String majorGroup;
    private String subjectRequirement;
    private Integer enrollCount;
    private Integer planCount;
    private Integer filedCount;

    public Integer getPlanCount() { return planCount; }
    public void setPlanCount(Integer value) { planCount = value; }
    public Integer getFiledCount() { return filedCount; }
    public void setFiledCount(Integer value) { filedCount = value; }
    private Integer minScore;
    private Integer minRank;
    @TableField(exist = false)
    private String estimatedRankRange;

    public String getEstimatedRankRange() { return estimatedRankRange; }
    public void setEstimatedRankRange(String value) { estimatedRankRange = value; }
    private Integer batchLineDiff;
    private String schoolProvince;
    private String schoolNature;
    @TableField("is_985")
    private Integer is985;
    @TableField("is_211")
    private Integer is211;
    private String province;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Integer getExamYear() {
        return examYear;
    }

    public void setExamYear(Integer examYear) {
        this.examYear = examYear;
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

    public String getCategory() {
        return category;
    }

    public void setCategory(String category) {
        this.category = category;
    }

    public String getBatch() {
        return batch;
    }

    public void setBatch(String batch) {
        this.batch = batch;
    }

    public String getEnrollType() {
        return enrollType;
    }

    public void setEnrollType(String enrollType) {
        this.enrollType = enrollType;
    }

    public String getMajorGroup() {
        return majorGroup;
    }

    public void setMajorGroup(String majorGroup) {
        this.majorGroup = majorGroup;
    }

    public String getSubjectRequirement() {
        return subjectRequirement;
    }

    public void setSubjectRequirement(String subjectRequirement) {
        this.subjectRequirement = subjectRequirement;
    }

    public Integer getEnrollCount() {
        return enrollCount;
    }

    public void setEnrollCount(Integer enrollCount) {
        this.enrollCount = enrollCount;
    }

    public Integer getMinScore() {
        return minScore;
    }

    public void setMinScore(Integer minScore) {
        this.minScore = minScore;
    }

    public Integer getMinRank() {
        return minRank;
    }

    public void setMinRank(Integer minRank) {
        this.minRank = minRank;
    }

    public Integer getBatchLineDiff() {
        return batchLineDiff;
    }

    public void setBatchLineDiff(Integer batchLineDiff) {
        this.batchLineDiff = batchLineDiff;
    }

    public String getSchoolProvince() {
        return schoolProvince;
    }

    public void setSchoolProvince(String schoolProvince) {
        this.schoolProvince = schoolProvince;
    }

    public String getSchoolNature() {
        return schoolNature;
    }

    public void setSchoolNature(String schoolNature) {
        this.schoolNature = schoolNature;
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

    public String getProvince() {
        return province;
    }

    public void setProvince(String province) {
        this.province = province;
    }
}
