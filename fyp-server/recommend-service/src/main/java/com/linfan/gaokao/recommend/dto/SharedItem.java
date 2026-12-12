package com.linfan.gaokao.recommend.dto;

import com.linfan.gaokao.recommend.entity.VolunteerItem;

import java.math.BigDecimal;

/** 分享页只需要这些志愿字段。备注、数据库标识和操作时间均为私有信息。 */
public record SharedItem(Integer sortOrder, String schoolName, String majorName, String batch,
                         String subjectRequirement, BigDecimal probability, String bucket, Integer predictedRank,
                         String majorGroup, String majorCode, String enrollType, String eligibility, String eligibilityNote,
                         Boolean referenceOnly, String historyScope, String evaluationReason) {
    public static SharedItem from(VolunteerItem item) {
        return new SharedItem(item.getSortOrder(), item.getSchoolName(), item.getMajorName(), item.getBatch(),
                item.getSubjectRequirement(), item.getProbability(), item.getBucket(), item.getPredictedRank(),
                item.getMajorGroup(), item.getMajorCode(), item.getEnrollType(), item.getEligibility(),
                item.getEligibilityNote(), item.getReferenceOnly(), item.getHistoryScope(), item.getEvaluationReason());
    }
}
