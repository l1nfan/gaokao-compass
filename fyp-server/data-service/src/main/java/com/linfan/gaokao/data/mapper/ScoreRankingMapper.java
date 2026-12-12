package com.linfan.gaokao.data.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linfan.gaokao.data.entity.ScoreRanking;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;
import java.util.Map;

/**
 * 一分一段 / 批次控制线 Mapper（模块5）。
 *
 * 数据说明（源数据 score_ranking_ds，约 11.7 万行）：
 *  - 一行 = 某省某年某科类某批次下的一个分数段；
 *  - score 可能是区间（如 "697-750"），score_value 取区间下限，便于数值查询；
 *  - cumulative_count 为该分数的最低位次（全省排名，跨批次连续累计）；
 *  - 少数省份（如新疆）的批次为空，表示该省该科类一分一段不分批次；
 *  - batch 非空的行同时携带该批次的批次控制线 control_line。
 */
@Mapper
public interface ScoreRankingMapper extends BaseMapper<ScoreRanking> {

    /** 一分一段公共查询列（均转成前端驼峰字段）。 */
    String RANKING_COLUMNS = "exam_year AS examYear, category, batch, score, "
            + "score_value AS scoreValue, segment_count AS segmentCount, "
            + "cumulative_count AS cumulativeCount, rank_range AS rankRange, "
            + "historical_score AS historicalScore, control_line AS controlLine, province ";

    /**
     * 考生省份选项。独立控制线不增加分段条数，允许查到仅有控制线的省份。
     */
    @Select("SELECT province AS `value`, MAX(n) AS count FROM ("
            + "SELECT province, COUNT(*) AS n FROM score_ranking GROUP BY province "
            + "UNION ALL SELECT DISTINCT province, 0 FROM official_control_line"
            + ") opts GROUP BY province ORDER BY count DESC, province")
    List<Map<String, Object>> selectProvinceOptions();

    /**
     * 年份选项。
     */
    @Select("SELECT exam_year AS `value`, MAX(n) AS count FROM ("
            + "SELECT exam_year, COUNT(*) AS n FROM score_ranking GROUP BY exam_year "
            + "UNION ALL SELECT DISTINCT exam_year, 0 FROM official_control_line"
            + ") opts GROUP BY exam_year ORDER BY exam_year DESC")
    List<Map<String, Object>> selectYearOptions();

    /**
     * 科类选项（随省份/年份动态变化）。
     */
    String SCOPE = "<where>"
            + "  <if test='province != null and province != \"\"'>AND province = #{province}</if>"
            + "  <if test='examYear != null'>AND exam_year = #{examYear}</if>"
            + "</where>";

    @Select("<script>"
            + "SELECT category AS `value`, MAX(n) AS count FROM ("
            + "SELECT category, COUNT(*) AS n FROM score_ranking " + SCOPE + " GROUP BY category "
            + "UNION ALL SELECT DISTINCT category, 0 FROM official_control_line " + SCOPE
            + ") opts GROUP BY category ORDER BY count DESC, category"
            + "</script>")
    List<Map<String, Object>> selectCategoryOptions(@Param("province") String province,
                                                   @Param("examYear") Integer examYear);

    /**
     * 批次选项（随省份/年份/科类动态变化）。
     */
    @Select("<script>"
            + "SELECT batch AS `value`, COUNT(*) AS count FROM score_ranking "
            + "<where>"
            + "  AND batch IS NOT NULL AND batch &lt;&gt; ''"
            + "  <if test='province != null and province != \"\"'>AND province = #{province}</if>"
            + "  <if test='examYear != null'>AND exam_year = #{examYear}</if>"
            + "  <if test='category != null and category != \"\"'>AND category = #{category}</if>"
            + "</where>"
            + "GROUP BY batch ORDER BY count DESC"
            + "</script>")
    List<Map<String, Object>> selectBatchOptions(@Param("province") String province,
                                                @Param("examYear") Integer examYear,
                                                @Param("category") String category);

    /**
     * 一分一段表分页查询。
     */
    @Select("<script>"
            + "SELECT " + RANKING_COLUMNS + "FROM score_ranking "
            + "<where>"
            + "  <if test='province != null and province != \"\"'>AND province = #{province}</if>"
            + "  <if test='examYear != null'>AND exam_year = #{examYear}</if>"
            + "  <if test='category != null and category != \"\"'>AND category = #{category}</if>"
            + "  <if test='batch != null and batch != \"\"'>AND batch = #{batch}</if>"
            + "</where>"
            + "ORDER BY score_value DESC, id ASC "
            + "LIMIT #{offset}, #{size}"
            + "</script>")
    List<Map<String, Object>> selectRankingPage(@Param("province") String province,
                                                @Param("examYear") Integer examYear,
                                                @Param("category") String category,
                                                @Param("batch") String batch,
                                                @Param("offset") long offset,
                                                @Param("size") long size);

    /**
     * 一分一段表总数。
     */
    @Select("<script>"
            + "SELECT COUNT(*) FROM score_ranking "
            + "<where>"
            + "  <if test='province != null and province != \"\"'>AND province = #{province}</if>"
            + "  <if test='examYear != null'>AND exam_year = #{examYear}</if>"
            + "  <if test='category != null and category != \"\"'>AND category = #{category}</if>"
            + "  <if test='batch != null and batch != \"\"'>AND batch = #{batch}</if>"
            + "</where>"
            + "</script>")
    long countRanking(@Param("province") String province,
                      @Param("examYear") Integer examYear,
                      @Param("category") String category,
                      @Param("batch") String batch);

    /**
     * 某省是否存在该科类的录取数据（用于判断旧科类回退是否适用，避免广东“理科”被映射成物理类）。
     * 不要求 min_rank 非空，只判断科类是否存在。
     */
    @Select("SELECT COUNT(*) FROM major_admission_score "
            + "WHERE province = #{province} AND category = #{category}")
    int countAdmissionCategory(@Param("province") String province,
                               @Param("category") String category);

    /**
     * 分数 -> 位次：找到 score_value &lt;= 输入分数、且分数最高的分数段，
     * 其 cumulative_count 即该分数的最低位次，rank_range 即位次区间。
     */
    @Select("<script>"
            + "SELECT " + RANKING_COLUMNS + "FROM score_ranking "
            + "WHERE province = #{province} AND exam_year = #{examYear} AND category = #{category} "
            + "  AND score_value IS NOT NULL AND score_value &lt;= #{score} "
            + "ORDER BY "
            + "  CASE "
            + "    WHEN batch = '本科批' AND control_line IS NOT NULL AND control_line &lt;= #{score} THEN 0 "
            + "    WHEN batch = '专科批' AND control_line IS NOT NULL AND control_line &lt;= #{score} THEN 1 "
            + "    WHEN batch = '专科批' THEN 2 "
            + "    ELSE 3 "
            + "  END, "
            + "  score_value DESC LIMIT 1"
            + "</script>")
    Map<String, Object> selectScoreToRank(@Param("province") String province,
                                          @Param("examYear") Integer examYear,
                                          @Param("category") String category,
                                          @Param("score") int score);

    /**
     * 位次 -> 分数：找到累计人数 &gt;= 输入位次、累计人数最小的分数段；
     * 同一累计人数存在多条（本段人数为 0 的分数）时取分数最高的一条。
     */
    @Select("<script>"
            + "SELECT " + RANKING_COLUMNS + "FROM score_ranking "
            + "WHERE province = #{province} AND exam_year = #{examYear} AND category = #{category} "
            + "  AND cumulative_count IS NOT NULL AND cumulative_count &gt;= #{rank} "
            + "ORDER BY cumulative_count ASC, score_value DESC LIMIT 1"
            + "</script>")
    Map<String, Object> selectRankToScore(@Param("province") String province,
                                          @Param("examYear") Integer examYear,
                                          @Param("category") String category,
                                          @Param("rank") int rank);

    /**
     * 指定省份/年份/科类下各批次控制线。另表中的计划类型不可省略，
     * 仅在这里展示，不参与无计划类型的位次换算、专业线差和录取概率计算。
     */
    @Select("<script>"
            + "SELECT batch AS batch, MAX(control_line) AS controlLine, NULL AS sourceUrl FROM score_ranking "
            + "WHERE province = #{province} AND exam_year = #{examYear} AND category = #{category} "
            + "  AND control_line IS NOT NULL "
            + "GROUP BY batch "
            + "UNION ALL "
            + "SELECT CONCAT(batch, '·', plan_type) AS batch, control_line AS controlLine, source_url AS sourceUrl "
            + "FROM official_control_line "
            + "WHERE province = #{province} AND exam_year = #{examYear} AND category = #{category} "
            + "ORDER BY controlLine DESC, batch"
            + "</script>")
    List<Map<String, Object>> selectControlLines(@Param("province") String province,
                                                 @Param("examYear") Integer examYear,
                                                 @Param("category") String category);

    /**
     * 控制线映射（不限定字段，按 省份+年份+科类+批次 分组，供录取检索计算线差）。
     */
    @Select("<script>"
            + "SELECT province, exam_year AS examYear, category, batch, "
            + "       MAX(control_line) AS controlLine FROM score_ranking "
            + "WHERE control_line IS NOT NULL "
            + "  <if test='province != null and province != \"\"'>AND province = #{province}</if>"
            + "  <if test='examYear != null'>AND exam_year = #{examYear}</if>"
            + "GROUP BY province, exam_year, category, batch"
            + "</script>")
    List<Map<String, Object>> selectControlLineRows(@Param("province") String province,
                                                   @Param("examYear") Integer examYear);
}
