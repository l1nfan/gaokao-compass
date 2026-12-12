package com.linfan.gaokao.user.dto;

import com.linfan.gaokao.user.entity.StudentProfile;

/** 家长只读字段白名单。邀请码及账户凭据仅本人可见。 */
public record ParentProfileVO(String realName, String province, Integer examYear, String category,
                              String subjectChoice, Integer score, Integer rankNo, String targetBatch,
                              String preferredProvinces, String preferredMajors, String preferredCities,
                              Integer maxTuition, String preferenceNote) {
    public static ParentProfileVO from(StudentProfile p) {
        return p == null ? null : new ParentProfileVO(p.getRealName(), p.getProvince(), p.getExamYear(),
                p.getCategory(), p.getSubjectChoice(), p.getScore(), p.getRankNo(), p.getTargetBatch(),
                p.getPreferredProvinces(), p.getPreferredMajors(), p.getPreferredCities(),
                p.getMaxTuition(), p.getPreferenceNote());
    }
}
