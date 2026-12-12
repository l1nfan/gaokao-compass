package com.linfan.gaokao.data.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linfan.gaokao.data.entity.EnrollmentPlan;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 招生计划 Mapper。
 *
 * 专业目录没有独立字典表，这里对 enrollment_plan 做聚合得到专业维度的统计。
 *
 * 数据口径：源数据集 enrollment_plan_ds 存在大量完全重复行（约 50%），
 * 已按全部业务字段做物理去重（见 scripts/dedup_enrollment_plan.py，657 万 -> 329 万），
 * 因此本 Mapper 中的 SUM(plan_count)/COUNT(*) 可直接统计，无需在查询时重复去重。
 */
@Mapper
public interface EnrollmentPlanMapper extends BaseMapper<EnrollmentPlan> {

    /**
     * 专业检索（聚合）。
     *
     * 返回：majorName、schoolCount（开设院校数）、planTotal（招生计划总数）、avgTuition（平均学费）。
     * 排序：默认按开设院校数倒序。
     */
    @Select("<script>"
            + "SELECT major_name AS majorName, "
            + "       COUNT(DISTINCT school_name) AS schoolCount, "
            + "       COALESCE(SUM(plan_count), 0) AS planTotal, "
            + "       ROUND(AVG(tuition)) AS avgTuition "
            + "FROM enrollment_plan "
            + "<where>"
            + "  <if test='province != null and province != \"\"'>AND province = #{province}</if>"
            + "  <if test='examYear != null'>AND exam_year = #{examYear}</if>"
            + "  <if test='category != null and category != \"\"'>AND category = #{category}</if>"
            + "  <if test='batch != null and batch != \"\"'>AND batch = #{batch}</if>"
            + "  <if test='subjectRequirement != null and subjectRequirement != \"\"'>"
            + "    AND subject_requirement = #{subjectRequirement}</if>"
            + "  <if test='keyword != null and keyword != \"\"'>"
            + "    AND major_name LIKE CONCAT('%', #{keyword}, '%')</if>"
            + "</where>"
            + "GROUP BY major_name "
            + "<choose>"
            + "  <when test='sortBy == \"planTotal\"'>ORDER BY planTotal DESC, majorName ASC</when>"
            + "  <when test='sortBy == \"majorName\"'>ORDER BY majorName ASC</when>"
            + "  <otherwise>ORDER BY schoolCount DESC, majorName ASC</otherwise>"
            + "</choose>"
            + "LIMIT #{offset}, #{size}"
            + "</script>")
    List<Map<String, Object>> selectMajorPage(@Param("province") String province,
                                            @Param("examYear") Integer examYear,
                                            @Param("category") String category,
                                            @Param("batch") String batch,
                                            @Param("subjectRequirement") String subjectRequirement,
                                            @Param("keyword") String keyword,
                                            @Param("sortBy") String sortBy,
                                            @Param("offset") long offset,
                                            @Param("size") long size);

    /**
     * 专业检索总数（与 selectMajorPage 条件保持一致）。
     */
    @Select("<script>"
            + "SELECT COUNT(DISTINCT major_name) FROM enrollment_plan "
            + "<where>"
            + "  <if test='province != null and province != \"\"'>AND province = #{province}</if>"
            + "  <if test='examYear != null'>AND exam_year = #{examYear}</if>"
            + "  <if test='category != null and category != \"\"'>AND category = #{category}</if>"
            + "  <if test='batch != null and batch != \"\"'>AND batch = #{batch}</if>"
            + "  <if test='subjectRequirement != null and subjectRequirement != \"\"'>"
            + "    AND subject_requirement = #{subjectRequirement}</if>"
            + "  <if test='keyword != null and keyword != \"\"'>"
            + "    AND major_name LIKE CONCAT('%', #{keyword}, '%')</if>"
            + "</where>"
            + "</script>")
    long countMajors(@Param("province") String province,
                     @Param("examYear") Integer examYear,
                     @Param("category") String category,
                     @Param("batch") String batch,
                     @Param("subjectRequirement") String subjectRequirement,
                     @Param("keyword") String keyword);

    record PlanFilter(String majorName, String majorKeyword, String schoolName, String schoolKeyword,
                      String province, Integer examYear, String category, String batch,
                      String subjectRequirement, long offset, long size) {}

    // 列表和计数共用条件，精确名字用于点入详情，关键字用于联想。
    String PLAN_WHERE = """
            FROM enrollment_plan
            <where>
              <if test="majorName != null">AND major_name = #{majorName}</if>
              <if test="schoolName != null">AND school_name = #{schoolName}</if>
              <if test="majorKeyword != null">AND major_name LIKE CONCAT('%', #{majorKeyword}, '%')</if>
              <if test="schoolKeyword != null">AND school_name LIKE CONCAT('%', #{schoolKeyword}, '%')</if>
              <if test="province != null">AND province = #{province}</if>
              <if test="examYear != null">AND exam_year = #{examYear}</if>
              <if test="category != null">AND category = #{category}</if>
              <if test="batch != null">AND batch = #{batch}</if>
              <if test="subjectRequirement != null">AND subject_requirement = #{subjectRequirement}</if>
            </where>
            """;

    @Select("""
            <script>
            SELECT id, school_name AS schoolName, school_code AS schoolCode, major_name AS majorName,
                   major_code AS majorCode, major_group AS majorGroup, major_note AS majorNote,
                   subject_requirement AS subjectRequirement, plan_count AS planCount,
                   duration_years AS durationYears, tuition, batch, enroll_type AS enrollType,
                   category, exam_year AS examYear, province
            """ + PLAN_WHERE + """
            ORDER BY plan_count DESC, school_name ASC, id ASC LIMIT #{offset}, #{size}
            </script>
            """)
    List<Map<String, Object>> selectMajorPlans(PlanFilter filter);

    @Select("<script>SELECT COUNT(*) " + PLAN_WHERE + "</script>")
    long countMajorPlans(PlanFilter filter);

    /**
     * 无筛选条件（仅关键字）的专业聚合检索：走 major_stats 汇总表。
     *
     * 说明：直接在 enrollment_plan（329 万行）上按专业分组会退化为索引扫描 + 随机回表，
     *      实测超过 60s；major_stats 为专业粒度预聚合表（由 scripts/refresh_major_stats.py 刷新），
     *      使无条件/关键字检索保持毫秒级。带省份、年份等筛选条件时仍走明细表的聚合查询。
     */
    @Select("<script>"
            + "SELECT major_name AS majorName, school_count AS schoolCount, "
            + "       plan_total AS planTotal, avg_tuition AS avgTuition "
            + "FROM major_stats "
            + "<where>"
            + "  <if test='keyword != null and keyword != \"\"'>"
            + "    AND major_name LIKE CONCAT('%', #{keyword}, '%')</if>"
            + "</where>"
            + "<choose>"
            + "  <when test='sortBy == \"planTotal\"'>ORDER BY planTotal DESC, majorName ASC</when>"
            + "  <when test='sortBy == \"majorName\"'>ORDER BY majorName ASC</when>"
            + "  <otherwise>ORDER BY schoolCount DESC, majorName ASC</otherwise>"
            + "</choose>"
            + "LIMIT #{offset}, #{size}"
            + "</script>")
    List<Map<String, Object>> selectMajorStatsPage(@Param("keyword") String keyword,
                                                   @Param("sortBy") String sortBy,
                                                   @Param("offset") long offset,
                                                   @Param("size") long size);

    /**
     * 无筛选条件的专业总数（与 selectMajorStatsPage 条件一致）。
     */
    @Select("<script>"
            + "SELECT COUNT(*) FROM major_stats "
            + "<where>"
            + "  <if test='keyword != null and keyword != \"\"'>"
            + "    AND major_name LIKE CONCAT('%', #{keyword}, '%')</if>"
            + "</where>"
            + "</script>")
    long countMajorStats(@Param("keyword") String keyword);

    /**
     * 选科要求选项（预聚合表 major_filter_options，毫秒级响应）。
     */
    @Select("<script>"
            + "SELECT value, SUM(cnt) AS count FROM major_filter_options "
            + "WHERE dim = 'subject' "
            + "<if test='province != null and province != \"\"'>AND province = #{province}</if>"
            + "<if test='examYear != null'>AND exam_year = #{examYear}</if>"
            + "GROUP BY value ORDER BY count DESC LIMIT 30"
            + "</script>")
    List<Map<String, Object>> selectSubjectRequirementOptions(@Param("province") String province,
                                                             @Param("examYear") Integer examYear);

    /**
     * 批次选项（预聚合表 major_filter_options）。
     */
    @Select("<script>"
            + "SELECT value, SUM(cnt) AS count FROM major_filter_options "
            + "WHERE dim = 'batch' "
            + "<if test='province != null and province != \"\"'>AND province = #{province}</if>"
            + "<if test='examYear != null'>AND exam_year = #{examYear}</if>"
            + "GROUP BY value ORDER BY count DESC LIMIT 30"
            + "</script>")
    List<Map<String, Object>> selectBatchOptions(@Param("province") String province,
                                                @Param("examYear") Integer examYear);

    /**
     * 科类选项（预聚合表 major_filter_options）。
     */
    @Select("<script>"
            + "SELECT value, SUM(cnt) AS count FROM major_filter_options "
            + "WHERE dim = 'category' "
            + "<if test='province != null and province != \"\"'>AND province = #{province}</if>"
            + "<if test='examYear != null'>AND exam_year = #{examYear}</if>"
            + "GROUP BY value ORDER BY count DESC"
            + "</script>")
    List<Map<String, Object>> selectCategoryOptions(@Param("province") String province,
                                                    @Param("examYear") Integer examYear);

    /**
     * 考生省份选项（预聚合表，按科类统计行数）。
     */
    @Select("SELECT province AS value, SUM(cnt) AS count FROM major_filter_options "
            + "WHERE dim = 'category' GROUP BY province ORDER BY count DESC")
    List<Map<String, Object>> selectProvinceOptions();

    /**
     * 年份选项（预聚合表）。
     */
    @Select("SELECT exam_year AS value, SUM(cnt) AS count FROM major_filter_options "
            + "WHERE dim = 'category' GROUP BY exam_year ORDER BY value DESC")
    List<Map<String, Object>> selectYearOptions();
}
