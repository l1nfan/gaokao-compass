package com.linfan.gaokao.recommend.service;

import com.baomidou.mybatisplus.extension.spring.MybatisSqlSessionFactoryBean;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.UserContext;
import com.linfan.gaokao.recommend.dto.ItemRequest;
import com.linfan.gaokao.recommend.dto.PlanRequest;
import com.linfan.gaokao.recommend.dto.RecommendRequest;
import com.linfan.gaokao.recommend.dto.SortRequest;
import com.linfan.gaokao.recommend.entity.VolunteerItem;
import com.linfan.gaokao.recommend.mapper.VolunteerPlanMapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.h2.jdbcx.JdbcDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import javax.sql.DataSource;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringJUnitConfig
@Sql(scripts = "/plan-fixture.sql", config = @SqlConfig(encoding = "UTF-8"))
class VolunteerPlanServiceTest {
    @Configuration
    @EnableTransactionManagement
    @MapperScan(basePackageClasses = VolunteerPlanMapper.class)
    @Import({VolunteerPlanService.class, RecommendationService.class, ProbabilityService.class,
            RankConverter.class, LineDiffCalculator.class, ModelConfigService.class, PlanPdfService.class})
    static class Config {
        @Bean
        DataSource dataSource() {
            JdbcDataSource db = new JdbcDataSource();
            db.setURL("jdbc:h2:mem:plans;MODE=MySQL;DATABASE_TO_UPPER=FALSE;DB_CLOSE_DELAY=-1");
            return db;
        }

        @Bean
        SqlSessionFactory sqlSessionFactory(DataSource db) throws Exception {
            MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
            factory.setDataSource(db);
            return factory.getObject();
        }

        @Bean
        DataSourceTransactionManager transactionManager(DataSource db) {
            return new DataSourceTransactionManager(db);
        }
    }

    @Autowired VolunteerPlanService plans;
    @Autowired RecommendationService recommendations;
    @Autowired RankConverter converter;
    @Autowired DataSource db;
    private final ObjectMapper json = new ObjectMapper().findAndRegisterModules();

    @BeforeEach
    void login() {
        UserContext.set(new UserContext.LoginUser(1L, "STUDENT", "test"));
    }

    @AfterEach
    void logout() {
        UserContext.clear();
    }

    @Test
    void keepsBothEndsOfTieAndCorrectsContradictoryRanks() {
        for (int rank : List.of(29982, 30000, 30891)) {
            assertThat(converter.resolve("广东", 2026, "物理类", 600, rank).rank()).isEqualTo(rank);
        }
        for (int rank : List.of(29981, 30892)) {
            assertThat(converter.resolve("广东", 2026, "物理类", 600, rank).rank()).isEqualTo(30891);
        }
        assertThat(converter.resolve("广东", 2027, "物理类", 600, 30000))
                .isEqualTo(new RankConverter.ScoreRank(600, 30000));
    }

    @Test
    void recommendationsDoNotMixProfileAndRequestGrades() {
        RecommendRequest request = new RecommendRequest();
        assertThat(candidate(request)).containsEntry("score", 600).containsEntry("rank", 30000);
        request.setScore(500);
        assertThat(candidate(request)).containsEntry("score", 500).containsEntry("rank", 181455);
        request.setRank(30000);
        assertThat(candidate(request)).containsEntry("rank", 181455);
        request.setScore(null);
        request.setRank(181000);
        assertThat(candidate(request)).containsEntry("score", 500).containsEntry("rank", 181000);
    }

    @Test
    void recommendationExplainsMissingTableAndAcceptsAnExplicitRank() {
        var request = new RecommendRequest();
        request.setCategory("体育类");
        request.setScore(550);
        assertThatThrownBy(() -> recommendations.recommend(request)).isInstanceOf(BizException.class)
                .hasMessageContainingAll("广东", "2026", "体育类", "暂未收录一分一段表", "填写实际位次")
                .hasMessageNotContaining("西藏");

        new JdbcTemplate(db).update("DELETE FROM score_ranking");
        request.setCategory("物理类");
        request.setRank(100000);
        assertThat(candidate(request)).containsEntry("score", 550).containsEntry("rank", 100000);
    }

    @Test
    void recommendationChecksTheMinimumAcrossAliasesAndIncludesTheBoundary() {
        var request = new RecommendRequest();
        request.setCategory("理科");
        request.setScore(499);
        assertThatThrownBy(() -> recommendations.recommend(request)).isInstanceOf(BizException.class)
                .hasMessageContainingAll("广东", "2026", "理科", "最低收录 500 分", "499 分", "填写实际位次");
        request.setCategory("物理类");
        request.setRank(181480);
        assertThat(candidate(request)).containsEntry("score", 499).containsEntry("rank", 181480);
        request.setRank(null);
        request.setScore(500);
        assertThat(candidate(request)).containsEntry("rank", 181455);
    }

    @Test
    void recommendationDistinguishesIncompleteRankFromMissingTable() {
        new JdbcTemplate(db).update("UPDATE score_ranking SET cumulative_count = NULL WHERE score_value = 600");
        var request = new RecommendRequest();
        request.setScore(600);
        assertThatThrownBy(() -> recommendations.recommend(request)).isInstanceOf(BizException.class)
                .hasMessageContainingAll("广东", "2026", "物理类", "600 分", "位次数据不完整", "填写实际位次");
    }

    @Test
    void changedScopeDoesNotReuseProfileGrades() {
        RecommendRequest request = new RecommendRequest();
        request.setExamYear(2025);
        assertThatThrownBy(() -> recommendations.recommend(request)).isInstanceOf(BizException.class)
                .hasMessageContaining("分数/位次");
    }

    @Test
    void planPreservesExactRankAcrossRecalculationAndSubmission() {
        long id = createPlan();
        plans.createItem(id, item("数学"));
        assertThat(plans.recompute(id)).containsEntry("rankNo", 30000);
        PlanRequest rename = new PlanRequest();
        rename.setName("改名");
        assertThat(plans.update(id, rename)).containsEntry("rankNo", 30000);
        assertThat(plans.submit(id)).containsEntry("rankNo", 30000).containsEntry("status", "CONFIRMED");
        assertThatThrownBy(() -> plans.update(id, rename)).isInstanceOf(BizException.class);
    }

    @Test
    void singleGradeUpdatesAndExplicitClearsArePersisted() throws Exception {
        long id = createPlan();
        plans.createItem(id, item("数学"));
        plans.update(id, json.readValue("{\"score\":500}", PlanRequest.class));
        assertThat(plans.detail(id)).containsEntry("rankNo", 181455);
        plans.update(id, json.readValue("{\"rankNo\":30000}", PlanRequest.class));
        assertThat(plans.detail(id)).containsEntry("score", 600).containsEntry("rankNo", 30000);
        plans.update(id, json.readValue("{\"score\":null,\"rankNo\":null}", PlanRequest.class));
        assertThat(plans.detail(id)).containsEntry("score", null).containsEntry("rankNo", null);
        assertThat(firstItem(id).getProbability()).isNull();
    }

    @Test
    void gradesAreValidatedAgainstPersistedProvince() {
        long id = createPlan();
        PlanRequest change = new PlanRequest();
        change.setScore(800);
        assertThatThrownBy(() -> plans.update(id, change)).isInstanceOf(BizException.class);
        change.setProvince("海南");
        change.setCategory("综合");
        assertThat(plans.update(id, change)).containsEntry("score", 800).containsEntry("rankNo", null);
    }

    @Test
    void unavailableMajorErasesStoredAssessmentAndCsvFields() {
        long id = createPlan();
        plans.createItem(id, item("数学"));
        VolunteerItem before = firstItem(id);
        assertThat(before.getProbability()).isNotNull();
        plans.updateItem(id, before.getId(), item("无历史专业"));
        VolunteerItem after = firstItem(id);
        assertThat(after.getProbability()).isNull();
        assertThat(after.getBucket()).isNull();
        assertThat(after.getPredictedRank()).isNull();
        assertThat(((Map<?, ?>) plans.assessment(id).get("gradient")).get("unknown")).isEqualTo(1);
        assertThat(plans.exportCsv(id)).doesNotContain("%").contains("无历史专业");
    }

    @Test
    void serializedShareOmitsPrivateNotesAndIdentifiers() throws Exception {
        long id = createPlan();
        plans.createItem(id, item("数学"));
        String code = (String) plans.createShare(id).get("shareCode");
        UserContext.clear();
        String response = json.writeValueAsString(plans.sharedPlan(code));
        assertThat(response).contains("数学", "probability").doesNotContain(
                "仅自己可见", "remark", "userId", "planId", "createdAt", "updatedAt", "\"id\"");
    }

    @Test
    void failureOnSecondItemRollsBackPlanAndFirstItem() throws Exception {
        long id = createPlan();
        plans.createItem(id, item("数学"));
        plans.createItem(id, item("统计学"));
        var before = firstItem(id).getProbability();
        new JdbcTemplate(db).execute("ALTER TABLE volunteer_item ADD CONSTRAINT require_last_probability "
                + "CHECK (sort_order <> 2 OR probability IS NOT NULL)");
        PlanRequest clear = json.readValue("{\"score\":null,\"rankNo\":null}", PlanRequest.class);
        assertThatThrownBy(() -> plans.update(id, clear)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(plans.detail(id)).containsEntry("score", 600).containsEntry("rankNo", 30000);
        assertThat(firstItem(id).getProbability()).isEqualByComparingTo(before);
    }

    @Test
    void failedReorderRestoresOriginalPositions() {
        long id = createPlan();
        plans.createItem(id, item("数学"));
        long first = firstItem(id).getId();
        plans.createItem(id, item("统计学"));
        JdbcTemplate jdbc = new JdbcTemplate(db);
        long second = jdbc.queryForObject("SELECT id FROM volunteer_item WHERE sort_order = 2", Long.class);
        jdbc.execute("ALTER TABLE volunteer_item ADD CONSTRAINT fixed_first "
                + "CHECK (major_name <> '数学' OR sort_order = 1)");
        SortRequest reverse = new SortRequest();
        reverse.setItemIds(List.of(second, first));
        assertThatThrownBy(() -> plans.reorder(id, reverse)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(jdbc.queryForList("SELECT sort_order FROM volunteer_item ORDER BY id", Integer.class))
                .containsExactly(1, 2);
    }

    @Test
    void failedCopyLeavesNeitherAnEmptyPlanNorPartialItems() {
        long id = createPlan();
        plans.createItem(id, item("数学"));
        plans.createItem(id, item("统计学"));
        JdbcTemplate jdbc = new JdbcTemplate(db);
        jdbc.execute("ALTER TABLE volunteer_item ADD CONSTRAINT reject_copied_second "
                + "CHECK (sort_order <> 2 OR plan_id = " + id + ")");
        assertThatThrownBy(() -> plans.duplicate(id)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(plans.list()).hasSize(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM volunteer_item", Integer.class)).isEqualTo(2);
    }

    @Test
    void failedDeletionKeepsExistingItems() {
        long id = createPlan();
        plans.createItem(id, item("数学"));
        JdbcTemplate jdbc = new JdbcTemplate(db);
        jdbc.execute("CREATE TABLE protected_plan (plan_id BIGINT REFERENCES volunteer_plan(id))");
        jdbc.update("INSERT INTO protected_plan VALUES (?)", id);
        assertThatThrownBy(() -> plans.delete(id)).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(firstItem(id).getMajorName()).isEqualTo("数学");
    }

    @Test
    void planWithoutSubjectChoiceUsesTheProfileSubjects() {
        JdbcTemplate jdbc = new JdbcTemplate(db);
        // 使用未被其他用例预热的年份，避免共享的单例目录缓存命中旧数据。
        jdbc.update("INSERT INTO enrollment_plan(province,exam_year,category,batch,school_name,major_name,"
                + "school_code,major_code,major_group,enroll_type,major_note,subject_requirement,plan_count,tuition) "
                + "VALUES ('广东',2027,'物理类','本科批','测试大学','数学','1001','01','（201）','普通类',NULL,"
                + "'首选物理，再选化学',10,5000)");
        jdbc.update("UPDATE student_profile SET subject_choice='物理+化学+生物' WHERE user_id=1");

        PlanRequest request = new PlanRequest();
        request.setName("未填选科的方案");
        request.setProvince("广东");
        request.setCategory("物理类");
        request.setExamYear(2027);
        request.setScore(600);
        request.setRankNo(30000);
        request.setFirstItem(item("数学"));
        long id = (long) plans.create(request).get("id");

        VolunteerItem evaluated = firstItem(id);
        assertThat(evaluated.getEligibility()).isEqualTo("MATCH");
        assertThat(evaluated.getEligibilityNote()).contains("按考生档案选科核验");
        assertThat(evaluated.getProbability()).isNotNull();

        jdbc.update("UPDATE student_profile SET subject_choice=NULL WHERE user_id=1");
        request.setName("未填选科且档案无选科");
        long unknown = (long) plans.create(request).get("id");
        assertThat(firstItem(unknown).getEligibility()).isEqualTo("UNKNOWN");
    }

    @Test
    void confirmedPlanRefreshesEvaluationWithoutChangingContent() {
        JdbcTemplate jdbc = new JdbcTemplate(db);
        jdbc.update("INSERT INTO enrollment_plan(province,exam_year,category,batch,school_name,major_name,"
                + "school_code,major_code,major_group,enroll_type,major_note,subject_requirement,plan_count,tuition) "
                + "VALUES ('广东',2027,'物理类','本科批','测试大学','数学','1001','01','（201）','普通类',NULL,"
                + "'首选物理，再选不限',10,5000)");
        jdbc.update("UPDATE student_profile SET subject_choice='物理+化学+生物' WHERE user_id=1");

        PlanRequest request = new PlanRequest();
        request.setName("已确认方案");
        request.setProvince("广东");
        request.setCategory("物理类");
        request.setExamYear(2027);
        request.setScore(600);
        request.setRankNo(30000);
        ItemRequest first = item("数学");
        first.setRemark("锁定备注");
        request.setFirstItem(first);
        long id = (long) plans.create(request).get("id");
        plans.submit(id);

        // 模拟旧版本留下的不完整评估：概率、资格和招生标识都缺失。
        jdbc.update("UPDATE volunteer_item SET probability=NULL,bucket=NULL,eligibility=NULL,eligibility_note=NULL,"
                + "history_scope=NULL,major_group=NULL,major_code=NULL,school_code=NULL,enroll_type=NULL WHERE plan_id=?", id);
        jdbc.update("UPDATE volunteer_plan SET model_version=NULL,data_version=NULL,evaluated_at=NULL WHERE id=?", id);

        var refreshed = plans.recompute(id);
        assertThat(refreshed).containsEntry("status", "CONFIRMED")
                .containsEntry("score", 600).containsEntry("rankNo", 30000);
        VolunteerItem item = firstItem(id);
        assertThat(item.getProbability()).isNotNull();
        assertThat(item.getEligibility()).isEqualTo("MATCH");
        assertThat(item.getMajorGroup()).isEqualTo("（201）");
        assertThat(item.getMajorCode()).isEqualTo("01");
        assertThat(item.getRemark()).isEqualTo("锁定备注");
        assertThat(item.getBatch()).isEqualTo("本科批");
    }

    @Test
    void cityPreferenceMatchesSuffixedNamesAndFallsBackWhenSparse() {
        JdbcTemplate jdbc = new JdbcTemplate(db);
        jdbc.update("INSERT INTO university(school_name,province,city,is_985,is_211) "
                + "VALUES ('测试大学','广东','广州市',1,1)");
        jdbc.update("INSERT INTO enrollment_plan(province,exam_year,category,batch,school_name,major_name,"
                + "school_code,major_code,major_group,enroll_type,major_note,subject_requirement,plan_count,tuition) "
                + "VALUES ('广东',2029,'物理类','本科批','测试大学','数学','1001','01','（201）','普通类',NULL,"
                + "'首选物理，再选不限',10,5000)");
        jdbc.update("UPDATE student_profile SET preferred_cities='广州' WHERE user_id=1");

        RecommendRequest request = new RecommendRequest();
        request.setProvince("广东");
        request.setCategory("物理类");
        request.setExamYear(2029);
        request.setScore(600);
        request.setRank(30000);

        var matched = recommendations.recommend(request);
        assertThat(((Number) matched.get("matchedCount")).intValue()).isGreaterThan(0);
        assertThat(((Map<?, ?>) matched.get("preferencesApplied")).get("cities"))
                .asList().containsExactly("广州");
        assertThat(matched).doesNotContainKey("cityFallbackNote");

        // 城市没有可匹配项目时补充其他城市，避免整个结果被清空。
        jdbc.update("UPDATE student_profile SET preferred_cities='珠海' WHERE user_id=1");
        var fallback = recommendations.recommend(request);
        assertThat(((Number) fallback.get("matchedCount")).intValue()).isGreaterThan(0);
        assertThat(fallback.get("cityFallbackNote").toString()).contains("珠海", "已补充其他城市");
    }

    private long createPlan() {
        PlanRequest request = new PlanRequest();
        request.setName("测试方案");
        request.setProvince("广东");
        request.setCategory("物理类");
        request.setExamYear(2026);
        request.setScore(600);
        request.setRankNo(30000);
        request.setRemark("方案仅自己可见");
        return (long) plans.create(request).get("id");
    }

    private ItemRequest item(String major) {
        ItemRequest request = new ItemRequest();
        request.setSchoolName("测试大学");
        request.setMajorName(major);
        request.setRemark("志愿仅自己可见");
        return request;
    }

    private VolunteerItem firstItem(long id) {
        return (VolunteerItem) ((List<?>) plans.detail(id).get("items")).get(0);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> candidate(RecommendRequest request) {
        return (Map<String, Object>) recommendations.recommend(request).get("candidate");
    }
}
