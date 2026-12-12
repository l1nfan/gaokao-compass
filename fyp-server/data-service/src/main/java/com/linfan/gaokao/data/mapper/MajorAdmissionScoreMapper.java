package com.linfan.gaokao.data.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linfan.gaokao.data.entity.MajorAdmissionScore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 专业录取分数 Mapper（模块5 录取数据检索）。
 */
@Mapper
public interface MajorAdmissionScoreMapper extends BaseMapper<MajorAdmissionScore> {

    /**
     * 录取数据统一检索：省份/年份/科类/批次/分数区间/位次区间/院校关键字/专业关键字/985/211 组合过滤，
     * 支持按分数、位次、录取人数排序，分页返回。
     */
    @Select("<script>"
            + "SELECT exam_year AS examYear, school_name AS schoolName, school_code AS schoolCode, "
            + "       major_name AS majorName, major_code AS majorCode, major_group AS majorGroup, "
            + "       subject_requirement AS subjectRequirement, major_note AS majorNote, category, batch, "
            + "       enroll_count AS enrollCount, min_score AS minScore, min_rank AS minRank, "
            + "       CASE WHEN min_rank IS NULL THEN (SELECT CONCAT(e.first_rank,'–',e.last_rank) "
            + "          FROM admission_rank_estimate e WHERE e.dataset='major_score' "
            + "          AND e.score_id=major_admission_score.id AND e.score_value=major_admission_score.min_score) "
            + "       END AS estimatedRankRange, "
            + "       school_province AS schoolProvince, school_nature AS schoolNature, "
            + "       is_985 AS is985, is_211 AS is211, province "
            + "FROM major_admission_score "
            + "<where>"
            + "  <if test='province != null and province != \"\"'>AND province = #{province}</if>"
            + "  <if test='examYear != null'>AND exam_year = #{examYear}</if>"
            + "  <if test='category != null and category != \"\"'>AND category = #{category}</if>"
            + "  <if test='batch != null and batch != \"\"'>AND batch = #{batch}</if>"
            + "  <if test='minScore != null'>AND min_score &gt;= #{minScore}</if>"
            + "  <if test='maxScore != null'>AND min_score &lt;= #{maxScore}</if>"
            + "  <if test='minRank != null'>AND min_rank &gt;= #{minRank}</if>"
            + "  <if test='maxRank != null'>AND min_rank &lt;= #{maxRank}</if>"
            + "  <if test='schoolKeyword != null and schoolKeyword != \"\"'>"
            + "    AND school_name LIKE CONCAT('%', #{schoolKeyword}, '%')</if>"
            + "  <if test='majorKeyword != null and majorKeyword != \"\"'>"
            + "    AND major_name LIKE CONCAT('%', #{majorKeyword}, '%')</if>"
            + "  <if test='subjectRequirement != null and subjectRequirement != \"\"'>"
            + "    AND subject_requirement = #{subjectRequirement}</if>"
            + "  <if test='is985 != null'>AND is_985 = #{is985}</if>"
            + "  <if test='is211 != null'>AND is_211 = #{is211}</if>"
            + "</where>"
            + "<choose>"
            // 使用同向主键作为次序，保证同分记录跨页稳定。
            + "  <when test='sortBy == \"scoreAsc\"'>ORDER BY min_score IS NULL, min_score ASC, id ASC</when>"
            + "  <when test='sortBy == \"rankAsc\"'>ORDER BY min_rank IS NULL, min_rank ASC, id ASC</when>"
            + "  <when test='sortBy == \"rankDesc\"'>ORDER BY min_rank DESC, id DESC</when>"
            + "  <when test='sortBy == \"enrollDesc\"'>ORDER BY enroll_count DESC, id DESC</when>"
            + "  <otherwise>ORDER BY min_score DESC, id DESC</otherwise>"
            + "</choose>"
            + "LIMIT #{offset}, #{size}"
            + "</script>")
    List<Map<String, Object>> selectScorePage(@Param("province") String province,
                                             @Param("examYear") Integer examYear,
                                             @Param("category") String category,
                                             @Param("batch") String batch,
                                             @Param("minScore") Integer minScore,
                                             @Param("maxScore") Integer maxScore,
                                             @Param("minRank") Integer minRank,
                                             @Param("maxRank") Integer maxRank,
                                             @Param("schoolKeyword") String schoolKeyword,
                                             @Param("majorKeyword") String majorKeyword,
                                             @Param("subjectRequirement") String subjectRequirement,
                                             @Param("is985") Integer is985,
                                             @Param("is211") Integer is211,
                                             @Param("sortBy") String sortBy,
                                             @Param("offset") long offset,
                                             @Param("size") long size);

    /**
     * 录取数据检索总数（与 selectScorePage 条件一致）。
     */
    @Select("<script>"
            + "SELECT COUNT(*) FROM major_admission_score "
            + "<where>"
            + "  <if test='province != null and province != \"\"'>AND province = #{province}</if>"
            + "  <if test='examYear != null'>AND exam_year = #{examYear}</if>"
            + "  <if test='category != null and category != \"\"'>AND category = #{category}</if>"
            + "  <if test='batch != null and batch != \"\"'>AND batch = #{batch}</if>"
            + "  <if test='minScore != null'>AND min_score &gt;= #{minScore}</if>"
            + "  <if test='maxScore != null'>AND min_score &lt;= #{maxScore}</if>"
            + "  <if test='minRank != null'>AND min_rank &gt;= #{minRank}</if>"
            + "  <if test='maxRank != null'>AND min_rank &lt;= #{maxRank}</if>"
            + "  <if test='schoolKeyword != null and schoolKeyword != \"\"'>"
            + "    AND school_name LIKE CONCAT('%', #{schoolKeyword}, '%')</if>"
            + "  <if test='majorKeyword != null and majorKeyword != \"\"'>"
            + "    AND major_name LIKE CONCAT('%', #{majorKeyword}, '%')</if>"
            + "  <if test='subjectRequirement != null and subjectRequirement != \"\"'>"
            + "    AND subject_requirement = #{subjectRequirement}</if>"
            + "  <if test='is985 != null'>AND is_985 = #{is985}</if>"
            + "  <if test='is211 != null'>AND is_211 = #{is211}</if>"
            + "</where>"
            + "</script>")
    long countScorePage(@Param("province") String province,
                        @Param("examYear") Integer examYear,
                        @Param("category") String category,
                        @Param("batch") String batch,
                        @Param("minScore") Integer minScore,
                        @Param("maxScore") Integer maxScore,
                        @Param("minRank") Integer minRank,
                        @Param("maxRank") Integer maxRank,
                        @Param("schoolKeyword") String schoolKeyword,
                        @Param("majorKeyword") String majorKeyword,
                        @Param("subjectRequirement") String subjectRequirement,
                        @Param("is985") Integer is985,
                        @Param("is211") Integer is211);

    /**
     * 考生省份选项（预聚合表 score_filter_options）。
     */
    @Select("SELECT province AS value, SUM(cnt) AS count FROM score_filter_options "
            + "WHERE dim = 'category' GROUP BY province ORDER BY count DESC")
    List<Map<String, Object>> selectProvinceOptions();

    /**
     * 年份选项（预聚合表 score_filter_options）。
     */
    @Select("SELECT exam_year AS value, SUM(cnt) AS count FROM score_filter_options "
            + "WHERE dim = 'category' GROUP BY exam_year ORDER BY value DESC")
    List<Map<String, Object>> selectYearOptions();

    /**
     * 科类选项（随省份/年份动态变化；预聚合表）。
     */
    @Select("<script>"
            + "SELECT value, SUM(cnt) AS count FROM score_filter_options "
            + "WHERE dim = 'category' "
            + "<if test='province != null and province != \"\"'>AND province = #{province}</if>"
            + "<if test='examYear != null'>AND exam_year = #{examYear}</if>"
            + "GROUP BY value ORDER BY count DESC"
            + "</script>")
    List<Map<String, Object>> selectCategoryOptions(@Param("province") String province,
                                                   @Param("examYear") Integer examYear);

    /**
     * 批次选项（随省份/年份/科类动态变化；预聚合表）。
     * 目前前端批次筛选不传科类，走预聚合；如传科类则回退到明细查询保证口径正确。
     */
    @Select("<script>"
            + "<choose>"
            + "  <when test='category != null and category != \"\"'>"
            + "    SELECT batch AS value, COUNT(*) AS count FROM major_admission_score "
            + "    <where>"
            + "      AND batch IS NOT NULL AND batch &lt;&gt; ''"
            + "      <if test='province != null and province != \"\"'>AND province = #{province}</if>"
            + "      <if test='examYear != null'>AND exam_year = #{examYear}</if>"
            + "      AND category = #{category}"
            + "    </where>"
            + "    GROUP BY batch ORDER BY count DESC"
            + "  </when>"
            + "  <otherwise>"
            + "    SELECT value, SUM(cnt) AS count FROM score_filter_options WHERE dim = 'batch' "
            + "    <if test='province != null and province != \"\"'>AND province = #{province}</if>"
            + "    <if test='examYear != null'>AND exam_year = #{examYear}</if>"
            + "    GROUP BY value ORDER BY count DESC"
            + "  </otherwise>"
            + "</choose>"
            + "</script>")
    List<Map<String, Object>> selectBatchOptions(@Param("province") String province,
                                                @Param("examYear") Integer examYear,
                                                @Param("category") String category);
}
