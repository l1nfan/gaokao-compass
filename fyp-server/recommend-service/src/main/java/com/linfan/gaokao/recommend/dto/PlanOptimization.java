package com.linfan.gaokao.recommend.dto;

import com.linfan.gaokao.recommend.entity.VolunteerItem;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

import java.util.List;
import java.util.Map;

/** 优化只接受原方案和服务端预览指纹。客户端不能指定待写入的志愿或评估结果。 */
public record PlanOptimization(Long planId, String name, String modelVersion, String dataVersion,
                               double thresholdWen, double thresholdBao, String planCoverage,
                               Map<String, Object> before, Map<String, Object> after,
                               List<Proposal> proposals, List<String> notes, boolean changed, String fingerprint) {
    public record Proposal(Integer previousOrder, VolunteerItem item, String reason,
                           String schoolProvince, String city, Integer tuition) {}

    public record Apply(@NotBlank @Pattern(regexp = "[0-9a-f]{64}", message = "请重新预览优化方案")
                        String fingerprint) {}
}
