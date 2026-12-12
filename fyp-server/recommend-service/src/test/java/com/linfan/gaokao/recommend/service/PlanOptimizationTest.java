package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.UserContext;
import com.linfan.gaokao.recommend.dto.PlanOptimization;
import com.linfan.gaokao.recommend.entity.VolunteerItem;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.jdbc.SqlConfig;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import javax.sql.DataSource;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringJUnitConfig(VolunteerPlanServiceTest.Config.class)
@TestPropertySource(properties = "test.scope=plan-optimization")
@Sql(scripts = "/plan-fixture.sql", config = @SqlConfig(encoding = "UTF-8"))
class PlanOptimizationTest {
    @Autowired VolunteerPlanService plans;
    @Autowired DataSource db;
    private JdbcTemplate sql;

    @BeforeEach
    void setup() {
        sql = new JdbcTemplate(db);
        UserContext.set(new UserContext.LoginUser(1L, "STUDENT", "student"));
        sql.update("""
                INSERT INTO volunteer_plan(id,user_id,name,province,exam_year,category,score,rank_no,status,
                subject_choice,remark,share_code) VALUES
                (1,1,'首选','广东',2026,'物理类',600,30000,'CONFIRMED','物理+化学+生物','保留备注','PRIVATE')
                """);
        sql.update("""
                INSERT INTO volunteer_item(plan_id,sort_order,school_name,major_name,batch,remark)
                VALUES (1,1,'甲校','计算机','本科批','第一志愿')
                """);
        sql.update("UPDATE student_profile SET max_tuition=6000, preferred_cities='广州、深圳' WHERE user_id=1");
        target("甲校", "计算机", 10000, "不限", null, 5000, "深圳");
        target("乙校", "计算机", 30000, "物理+化学", null, 6000, "广州");
        target("丙校", "计算机", 60000, "不限", "智能方向", 5000, "深圳");
    }

    private void target(String school, String major, int rank, String subjects, String note, Integer tuition, String city) {
        sql.update("INSERT INTO university(school_name,province,city) VALUES (?,'广东',?)", school, city);
        sql.update("""
                INSERT INTO enrollment_plan VALUES
                ('广东',2026,'物理类','本科批',?,?, '1101','01','（218）','普通类',?,?,2,?)
                """, school, major, note, subjects, tuition);
        for (int year : List.of(2024, 2025)) {
            sql.update("""
                    INSERT INTO major_admission_score(province,exam_year,category,batch,school_name,major_name,
                        min_rank,min_score,major_group)
                    VALUES ('广东',?,'物理类','本科批',?,?,?,600,'（218）')
                    """, year, school, major, rank);
        }
    }

    @AfterEach void logout() { UserContext.clear(); }

    @Test
    void previewDoesNotWriteAndConfirmationCreatesOnlyAnUnsharedDraft() {
        var originalPlan = sql.queryForMap("SELECT * FROM volunteer_plan");
        var originalItem = sql.queryForMap("SELECT * FROM volunteer_item");
        var preview = plans.previewOptimization(1L, false);
        assertThat(preview.changed()).isTrue();
        assertThat(preview.fingerprint()).matches("[a-f0-9]{64}");
        assertThat(preview.before()).containsEntry("riskLevel", "高风险");
        assertThat(preview.after()).containsEntry("schoolCount", 3).containsEntry("riskLevel", "均衡");
        assertThat(preview.proposals()).extracting(p -> p.item().getBucket()).containsExactly("冲", "稳", "保");
        assertThat(preview.proposals()).extracting(PlanOptimization.Proposal::previousOrder).containsExactly(1, null, null);
        assertThat(sql.queryForMap("SELECT * FROM volunteer_plan")).isEqualTo(originalPlan);
        assertThat(sql.queryForMap("SELECT * FROM volunteer_item")).isEqualTo(originalItem);

        var copy = plans.applyOptimization(1L, preview.fingerprint());
        assertThat(copy).containsEntry("status", "DRAFT").containsEntry("rankNo", 30000)
                .containsEntry("name", "首选（优化）").containsEntry("remark", "保留备注");
        assertThat(sql.queryForObject("SELECT share_code FROM volunteer_plan WHERE id=?", String.class, copy.get("id"))).isNull();
        assertThat(sql.queryForMap("SELECT * FROM volunteer_plan WHERE id=1")).isEqualTo(originalPlan);
        assertThat(sql.queryForMap("SELECT * FROM volunteer_item WHERE plan_id=1")).isEqualTo(originalItem);
        @SuppressWarnings("unchecked")
        var items = (List<VolunteerItem>) copy.get("items");
        assertThat(items).extracting(VolunteerItem::getSchoolName).containsExactly("甲校", "乙校", "丙校");
        assertThat(items.get(0).getRemark()).isEqualTo("第一志愿");
        assertThat(items.get(2).getMajorNote()).isEqualTo("智能方向");
        assertThat(items.get(2).getMajorGroup()).isEqualTo("（218）");
        assertThat(items.get(2).getMajorCode()).isEqualTo("01");
        var balanced = plans.previewOptimization((Long) copy.get("id"), true);
        assertThat(balanced.changed()).isFalse();
        assertThat(balanced.notes().toString()).contains("无需生成新草稿");
    }

    @Test
    void excludesUnverifiedIneligibleExpensiveWrongCityAndUnrelatedProjects() {
        sql.update("DELETE FROM enrollment_plan WHERE school_name='丙校'");
        target("不符", "计算机", 70000, "政治", null, 5000, "深圳");
        target("资格", "计算机", 70000, "不限", "需体检", 5000, "深圳");
        target("合作", "计算机", 70000, "不限", "中外合作", 5000, "深圳");
        target("超支", "计算机", 70000, "不限", null, 7000, "深圳");
        target("未定", "计算机", 70000, "不限", null, null, "深圳");
        target("外地", "计算机", 70000, "不限", null, 5000, "珠海");
        target("专业", "心理学", 70000, "不限", null, 5000, "深圳");
        var preview = plans.previewOptimization(1L, true);
        assertThat(preview.proposals()).extracting(p -> p.item().getSchoolName()).containsExactly("甲校", "乙校");
        assertThat(preview.notes().toString()).contains("没有更多");
        sql.update("UPDATE student_profile SET preferred_majors='计算机,心理'");
        assertThat(plans.previewOptimization(1L, true).proposals()).extracting(p -> p.item().getSchoolName())
                .containsExactly("甲校", "乙校", "专业");
    }

    @Test
    void reordersKnownItemsButKeepsConflictingItemInPlace() {
        target("待核验", "计算机", 70000, "政治", null, 5000, "深圳");
        sql.update("UPDATE volunteer_item SET sort_order=3");
        sql.update("""
                INSERT INTO volunteer_item(plan_id,sort_order,school_name,major_name,batch)
                VALUES (1,1,'丙校','计算机','本科批'),(1,2,'待核验','计算机','本科批'),(1,4,'乙校','计算机','本科批')
                """);
        var preview = plans.previewOptimization(1L, true);
        assertThat(preview.proposals()).extracting(PlanOptimization.Proposal::previousOrder).containsExactly(3, 2, 4, 1);
        assertThat(preview.proposals().get(1).item().getEligibility()).isEqualTo("MISMATCH");
        assertThat(preview.after()).containsEntry("riskLevel", "选科冲突");
    }

    @Test
    void diversifiesConcentrationWithoutRemovingOriginalChoices() {
        sql.update("UPDATE volunteer_item SET school_name='乙校'");
        sql.update("""
                INSERT INTO volunteer_item(plan_id,sort_order,school_name,major_name,batch)
                VALUES (1,2,'乙校','软件工程','本科批')
                """);
        target("乙校", "软件工程", 70000, "不限", null, 5000, "广州");
        target("丁校", "软件工程", 30000, "不限", null, 5000, "广州");
        var preview = plans.previewOptimization(1L, true);
        assertThat(preview.before()).containsEntry("riskLevel", "院校集中");
        assertThat(preview.after()).containsEntry("riskLevel", "均衡").containsEntry("maxSchoolSharePercent", 50.0);
        assertThat(preview.proposals()).extracting(p -> p.item().getSchoolName()).containsExactly("乙校", "丁校", "乙校", "丙校");
        assertThat(preview.proposals().get(1).reason()).contains("分散同校风险");
    }

    @Test
    void refusesToCombineDifferentBatches() {
        sql.update("""
                INSERT INTO volunteer_item(plan_id,sort_order,school_name,major_name,batch)
                VALUES (1,2,'乙校','计算机','本科提前批')
                """);
        var preview = plans.previewOptimization(1L, true);
        assertThat(preview.changed()).isFalse();
        assertThat(preview.notes().toString()).contains("不同批次");
    }

    @Test
    void reservesTheOnlyStableSchoolWhenItAlsoHasTheHighestSafetyEstimate() {
        target("乙校", "计算机科学", 90000, "不限", null, 5000, "广州");
        sql.update("UPDATE student_profile SET preferred_majors='计算机'");
        sql.update("UPDATE major_admission_score SET min_rank=34000 WHERE school_name='丙校'");
        sql.update("UPDATE volunteer_item SET major_name='计算机科学'");
        sql.update("UPDATE enrollment_plan SET major_name='计算机科学' WHERE school_name='甲校'");
        sql.update("UPDATE major_admission_score SET major_name='计算机科学' WHERE school_name='甲校'");
        var preview = plans.previewOptimization(1L, true);
        assertThat(preview.proposals()).extracting(p -> p.item().getSchoolName()).containsExactly("甲校", "乙校", "丙校");
        assertThat(preview.proposals().get(1).item().getBucket()).isEqualTo("稳");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "UPDATE volunteer_plan SET status='DRAFT'",
            "UPDATE volunteer_item SET remark='其他设备刚刚保存'",
            "UPDATE student_profile SET max_tuition=4500",
            "UPDATE enrollment_plan SET tuition=5100 WHERE school_name='丙校'",
            "DELETE FROM enrollment_plan WHERE school_name='乙校'",
            "INSERT INTO sys_config VALUES ('data.version','gd-new')",
            "INSERT INTO sys_config VALUES ('probability.threshold.wen','0.55')"
    })
    void rejectsStalePreviewEvenWhileCatalogAndModelAreCached(String change) {
        var preview = plans.previewOptimization(1L, false);
        sql.update(change);
        assertThatThrownBy(() -> plans.applyOptimization(1L, preview.fingerprint())).isInstanceOf(BizException.class)
                .hasMessageContaining("重新预览");
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM volunteer_plan", Integer.class)).isEqualTo(1);
    }

    @Test
    void rejectsForeignPlansAndRevokedParentBindings() {
        UserContext.set(new UserContext.LoginUser(4L, "PARENT", "parent"));
        sql.update("INSERT INTO parent_binding VALUES (4,1,1)");
        assertThatThrownBy(() -> plans.previewOptimization(1L, true)).hasMessageContaining("无权访问");
        assertThatThrownBy(() -> plans.applyOptimization(1L, "a".repeat(64))).hasMessageContaining("无权访问");
        sql.update("UPDATE volunteer_plan SET user_id=4, student_user_id=1, status='DRAFT'");
        var preview = plans.previewOptimization(1L, true);
        var copy = plans.applyOptimization(1L, preview.fingerprint());
        assertThat(copy).containsEntry("studentUserId", 1L);
        sql.update("UPDATE parent_binding SET status=0");
        assertThatThrownBy(() -> plans.applyOptimization(1L, preview.fingerprint())).hasMessageContaining("未绑定或已解绑");
    }

    @ParameterizedTest
    @ValueSource(strings = {"DELETE FROM volunteer_item", "DELETE FROM enrollment_plan",
            "UPDATE volunteer_plan SET rank_no=NULL, score=NULL", "UPDATE volunteer_plan SET exam_year=NULL"})
    void unavailablePlansGiveReasonsAndCannotGenerateCopies(String change) {
        sql.update(change);
        var preview = plans.previewOptimization(1L, true);
        assertThat(preview.changed()).isFalse();
        assertThat(preview.notes()).isNotEmpty();
        assertThatThrownBy(() -> plans.applyOptimization(1L, "a".repeat(64))).isInstanceOf(BizException.class);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM volunteer_plan", Integer.class)).isEqualTo(1);
    }

    @Test
    void rollsBackDraftAndInsertedItemsIfALaterItemFails() {
        var preview = plans.previewOptimization(1L, true);
        sql.execute("ALTER TABLE volunteer_item ADD CONSTRAINT fail_second_item CHECK (sort_order != 2)");
        assertThatThrownBy(() -> plans.applyOptimization(1L, preview.fingerprint()))
                .isInstanceOf(DataIntegrityViolationException.class);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM volunteer_plan", Integer.class)).isEqualTo(1);
        assertThat(sql.queryForObject("SELECT COUNT(*) FROM volunteer_item", Integer.class)).isEqualTo(1);
    }
}
