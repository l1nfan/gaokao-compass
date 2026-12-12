package com.linfan.gaokao.recommend.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.UserContext;
import com.linfan.gaokao.recommend.dto.AiIntentRequest;
import com.linfan.gaokao.recommend.dto.RecommendRequest;
import com.linfan.gaokao.recommend.service.RecommendationService;
import com.linfan.gaokao.recommend.service.VolunteerPlanService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class AiServiceTest {
    private final DeepSeekClient client = mock(DeepSeekClient.class);
    private final RecommendationService recommendations = mock(RecommendationService.class);
    private final VolunteerPlanService plans = mock(VolunteerPlanService.class);
    private final AiService service = new AiService(new ObjectMapper(), client, recommendations, plans);

    private AiIntentRequest request(String text) {
        RecommendRequest current = new RecommendRequest();
        current.setProvince("广东");
        current.setExamYear(2026);
        current.setCategory("物理类");
        current.setScore(600);
        current.setRank(30000);
        AiIntentRequest request = new AiIntentRequest();
        request.setCurrent(current);
        request.setText(text);
        return request;
    }

    @Test
    void masksFreeTextAndFormValuesBeforeCallingProvider() {
        AiIntentRequest request = request("我叫小明，１３８-００００-００００，test@example.org，"
                + "11000020000101000X，广东物理类 600 分，想学计算机");
        request.getCurrent().setMajorKeyword("计算机，微信号：example_user");
        when(client.completeJson(anyString(), anyString())).thenReturn("{}");
        service.parseIntent(request);
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(client).completeJson(anyString(), prompt.capture());
        assertThat(prompt.getValue())
                .contains("计算机", "600", "30000", "[已隐藏]")
                .doesNotContain("小明", "１３８", "138", "test@example.org", "1100002", "example_user");
    }

    @Test
    void explanationAndAuditSanitizeNestedUserFieldsAndOmitIdentifiers() {
        when(client.completeJson(anyString(), anyString())).thenReturn("{}");
        RecommendRequest current = request("测试").getCurrent();
        when(recommendations.recommend(current)).thenReturn(Map.of(
                "candidate", Map.of("province", "广东", "score", 600, "realName", "小明"),
                "preferencesApplied", Map.of("majors", List.of("计算机", "test@example.org"))));
        service.explain(current);
        when(plans.assessment(123L)).thenReturn(Map.of("planId", 123L, "items",
                List.of(Map.of("schoolName", "某大学，电话13800000000", "remark", "私人备注"))));
        UserContext.set(new UserContext.LoginUser(1L, "STUDENT", "test"));
        try {
            service.audit(123L);
        } finally {
            UserContext.clear();
        }
        ArgumentCaptor<String> prompt = ArgumentCaptor.forClass(String.class);
        verify(client, times(2)).completeJson(anyString(), prompt.capture());
        assertThat(prompt.getAllValues().get(0)).contains("广东", "计算机", "600")
                .doesNotContain("小明", "test@example.org");
        assertThat(prompt.getAllValues().get(1)).contains("某大学")
                .doesNotContain("planId", "13800000000", "私人备注");
    }

    @Test
    void intentUsesCandidateSubjectsWithoutAnExactRequirementFilter() {
        when(client.completeJson(anyString(), anyString())).thenReturn(
                "{\"subjectChoice\":\"物理+化学+生物\",\"subjectRequirement\":\"首选历史，再选不限\"}",
                "{\"subjectRequirement\":\"首选物理，再选化学\"}");
        assertThat(conditions("我选物理、化学和生物")).containsEntry("subjectChoice", "物理+化学+生物")
                .doesNotContainKey("subjectRequirement");
        assertThat(conditions("想读化学专业")).doesNotContainKeys("subjectChoice", "subjectRequirement");
    }

    @Test
    void changingScopeOrOneGradeDropsTheStaleCounterpart() {
        when(client.completeJson(anyString(), anyString())).thenReturn(
                "{\"score\":500,\"rank\":30000}", "{\"score\":600,\"rank\":10000}", "{\"examYear\":2025}");
        assertThat(conditions("500 分")).containsEntry("score", 500).containsEntry("rank", null);
        assertThat(conditions("10000 位")).containsEntry("rank", 10000).containsEntry("score", null);
        assertThat(conditions("改到 2025 年")).containsEntry("examYear", 2025).containsEntry("rank", null);
    }

    @Test
    void hainanKeepsItsActualScoreAndOtherInvalidScoresAreRejected() {
        when(client.completeJson(anyString(), anyString()))
                .thenReturn("{\"province\":\"海南\",\"score\":900}", "{\"score\":900}");
        assertThat(conditions("海南 900 分")).containsEntry("score", 900).containsEntry("rank", null);
        assertThatThrownBy(() -> conditions("广东 900 分")).isInstanceOf(BizException.class);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> conditions(String text) {
        return (Map<String, Object>) service.parseIntent(request(text)).get("conditions");
    }
}
