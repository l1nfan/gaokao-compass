package com.linfan.gaokao.recommend.mapper;

import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 概率内核数据访问（只读）：一分一段、批次控制线、录取数据。
 *
 * 保留历史明细，按可比招生项目在应用层匹配。
 *
 * 科类参数使用 List&lt;String&gt;：新高考改革过渡省份（物理类↔理科、历史类↔文科）
 * 可在一次查询中同时匹配新旧科类，避免 2022~2024 年历史数据缺失。
 */
@Mapper
public interface ProbabilityDataMapper {

    /**
     * 分数 -> 位次：取 score_value <= 分数 的最高分数段。
     * 同一分数在本科批/专科批各有一行时，优先选考生分数已达到控制线的批次，
     * 避免 2026 本科分数返回“专科批 / 控制线 200”的错误元数据。
     */
    @Select("SELECT cumulative_count AS rankNo, segment_count AS segmentCount, score, score_value AS scoreValue, "
            + "       rank_range AS rankRange, batch, control_line AS controlLine "
            + "FROM score_ranking "
            + "WHERE province = #{province} AND exam_year = #{examYear} AND category = #{category} "
            + "  AND score_value IS NOT NULL AND score_value <= #{score} "
            + "ORDER BY "
            + "  CASE "
            + "    WHEN batch = '本科批' AND control_line IS NOT NULL AND control_line <= #{score} THEN 0 "
            + "    WHEN batch = '专科批' AND control_line IS NOT NULL AND control_line <= #{score} THEN 1 "
            + "    WHEN batch = '专科批' THEN 2 "
            + "    ELSE 3 "
            + "  END, "
            + "  score_value DESC LIMIT 1")
    Map<String, Object> selectScoreToRank(@Param("province") String province,
                                          @Param("examYear") Integer examYear,
                                          @Param("category") String category,
                                          @Param("score") int score);

    /**
     * 位次 -> 分数段：取 cumulative_count >= 位次 的最小累计人数，同一累计人数取分数最高的一条。
     */
    @Select("SELECT cumulative_count AS rankNo, score, score_value AS scoreValue, "
            + "       rank_range AS rankRange, batch, control_line AS controlLine "
            + "FROM score_ranking "
            + "WHERE province = #{province} AND exam_year = #{examYear} AND category = #{category} "
            + "  AND cumulative_count IS NOT NULL AND cumulative_count >= #{rank} "
            + "ORDER BY cumulative_count ASC, score_value DESC LIMIT 1")
    Map<String, Object> selectRankToScore(@Param("province") String province,
                                          @Param("examYear") Integer examYear,
                                          @Param("category") String category,
                                          @Param("rank") long rank);

    /**
     * 某年一分一段整表（回测时在内存中做位次↔分数换算，避免逐条查询）。
     */
    @Select("<script>"
            + "SELECT score_value AS scoreValue, cumulative_count AS cumulativeCount, segment_count AS segmentCount "
            + "FROM score_ranking "
            + "WHERE province = #{province} AND exam_year = #{examYear} "
            + "  AND category IN <foreach collection='categories' item='cat' open='(' separator=',' close=')'>#{cat}</foreach> "
            + "  AND score_value IS NOT NULL AND cumulative_count IS NOT NULL "
            + "ORDER BY score_value DESC"
            + "</script>")
    List<Map<String, Object>> selectRankingRows(@Param("province") String province,
                                                @Param("categories") List<String> categories,
                                                @Param("examYear") Integer examYear);

    /**
     * 指定年份（目标年）的批次控制线。
     */
    @Select("SELECT MAX(control_line) FROM score_ranking "
            + "WHERE province = #{province} AND exam_year = #{examYear} AND category = #{category} "
            + "  AND batch = #{batch} AND control_line IS NOT NULL")
    Integer selectControlLine(@Param("province") String province,
                              @Param("examYear") Integer examYear,
                              @Param("category") String category,
                              @Param("batch") String batch);

    /**
     * 批量控制线：按 年份 + 批次 分组（科类可传新旧科类别名）。
     */
    @Select("<script>"
            + "SELECT exam_year AS examYear, batch, MAX(control_line) AS controlLine "
            + "FROM score_ranking "
            + "WHERE province = #{province} "
            + "  AND category IN <foreach collection='categories' item='cat' open='(' separator=',' close=')'>#{cat}</foreach> "
            + "  AND control_line IS NOT NULL "
            + "  <if test='fromYear != null'>AND exam_year &gt;= #{fromYear}</if>"
            + "  <if test='toYear != null'>AND exam_year &lt;= #{toYear}</if>"
            + "GROUP BY exam_year, batch"
            + "</script>")
    List<Map<String, Object>> selectControlLines(@Param("province") String province,
                                                 @Param("categories") List<String> categories,
                                                 @Param("fromYear") Integer fromYear,
                                                 @Param("toYear") Integer toYear);

    /**
     * 某省份/年份/科类在录取数据中是否有记录（用于推荐失败时提示可用科类）。
     */
    @Select("SELECT DISTINCT category FROM major_admission_score "
            + "WHERE province = #{province} AND exam_year = #{examYear} AND min_rank IS NOT NULL "
            + "ORDER BY category")
    List<String> selectCategories(@Param("province") String province,
                                  @Param("examYear") Integer examYear);

    /**
     * 某省份是否存在该科类的录取数据（用于判断“旧科类映射”是否适用于该省）。
     * 注意：只判断科类是否存在于数据中，不要求 min_rank 非空（西藏等省份位次为空但科类存在）。
     */
    @Select("SELECT COUNT(*) FROM major_admission_score "
            + "WHERE province = #{province} AND category = #{category}")
    int countCategory(@Param("province") String province,
                      @Param("category") String category);

    record RankingCoverage(long rowCount, Integer minScore) {}

    /** 仅在换算失败时查询，区分无表、低于收录范围和已有记录缺少有效位次。 */
    @Select("<script>"
            + "SELECT COUNT(*) AS rowCount, MIN(CASE WHEN cumulative_count IS NOT NULL THEN score_value END) AS minScore "
            + "FROM score_ranking "
            + "WHERE province = #{province} AND exam_year = #{examYear} "
            + "  AND category IN <foreach collection='categories' item='cat' open='(' separator=',' close=')'>#{cat}</foreach>"
            + "</script>")
    RankingCoverage selectRankingCoverage(@Param("province") String province,
                                          @Param("examYear") Integer examYear,
                                          @Param("categories") List<String> categories);

    /**
     * 某年份专业录取门槛。投档线可用于查询，不能充当专业录取线或回测标签。
     */
    @Select("<script>"
            + "SELECT s.school_name AS schoolName, s.major_name AS majorName, s.exam_year AS examYear, "
            + "       s.category, s.batch, s.school_code AS schoolCode, s.major_code AS majorCode, s.min_score AS minScore, s.min_rank AS minRank, "
            + "       s.major_group AS majorGroup, s.school_province AS schoolProvince, u.city AS city, "
            + "       s.is_985 AS is985, s.is_211 AS is211, s.major_note AS majorNote, "
            + "       s.subject_requirement AS subjectRequirement "
            + "FROM major_admission_score s "
            + "LEFT JOIN (SELECT school_name, MAX(city) AS city FROM university GROUP BY school_name) u "
            + "       ON u.school_name = s.school_name "
            + "WHERE s.province = #{province} "
            + "  AND s.category IN <foreach collection='categories' item='cat' open='(' separator=',' close=')'>#{cat}</foreach> "
            + "  AND s.exam_year = #{examYear} "
            + "  AND s.min_rank IS NOT NULL AND s.min_score IS NOT NULL"
            + "  AND (s.major_note IS NULL OR s.major_note NOT LIKE '%专业投档口径%')"
            + "</script>")
    List<Map<String, Object>> selectYearTargets(@Param("province") String province,
                                                @Param("categories") List<String> categories,
                                                @Param("examYear") int examYear);

    /** 当年计划是唯一在招依据。完整保留招生类型、组别和专业方向。 */
    @Select("""
            SELECT p.exam_year AS examYear, p.school_name AS schoolName, p.major_name AS majorName,
                   p.school_code AS schoolCode, p.major_code AS majorCode, p.major_group AS majorGroup,
                   p.batch, p.enroll_type AS enrollType, p.major_note AS majorNote,
                   p.subject_requirement AS subjectRequirement, p.tuition, p.plan_count AS planCount,
                   u.province AS schoolProvince, u.city AS city, u.is985, u.is211
            FROM enrollment_plan p
            LEFT JOIN (
                SELECT school_name, MAX(province) AS province, MAX(city) AS city,
                       MAX(is_985) AS is985, MAX(is_211) AS is211
                FROM university GROUP BY school_name
            ) u ON u.school_name = p.school_name
            WHERE p.province = #{province} AND p.category = #{category} AND p.exam_year = #{examYear}
            """)
    List<Map<String, Object>> selectPlans(@Param("province") String province,
                                          @Param("category") String category,
                                          @Param("examYear") int year);

    @Select("SELECT status FROM dataset_coverage WHERE dataset='plan' AND province=#{province} "
            + "AND category=#{category} AND exam_year=#{examYear}")
    String planCoverage(@Param("province") String province, @Param("category") String category,
                        @Param("examYear") int year);

    @Select("""
            SELECT history_year AS historyYear, project,
                   target_school AS targetSchool, target_major AS targetMajor,
                   target_batch AS targetBatch, target_group AS targetGroup,
                   history_school AS historySchool, history_major AS historyMajor,
                   history_batch AS historyBatch, history_group AS historyGroup
            FROM admission_mapping
            WHERE province = #{province} AND category = #{category} AND target_year = #{examYear}
              AND history_year BETWEEN #{examYear} - 3 AND #{examYear} - 1
              AND verified = 1 AND TRIM(source_note) <> ''
            """)
    List<Map<String, Object>> verifiedMappings(@Param("province") String province, @Param("category") String category,
                                               @Param("examYear") int year);

    @Select("""
            SELECT school_name AS previousName, new_school_name AS currentName,
                   province, city, ownership, address, website
            FROM university
            WHERE school_name IN (SELECT school_name FROM university WHERE new_school_name IS NOT NULL)
               OR school_name IN (SELECT new_school_name FROM university WHERE new_school_name IS NOT NULL)
            """)
    List<Map<String, Object>> schoolNames();
}
