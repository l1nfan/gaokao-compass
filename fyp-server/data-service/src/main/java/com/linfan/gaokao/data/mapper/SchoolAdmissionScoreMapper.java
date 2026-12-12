package com.linfan.gaokao.data.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.linfan.gaokao.data.entity.SchoolAdmissionScore;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import java.util.List;

/**
 * 院校（专业组）录取分数 Mapper。
 */
@Mapper
public interface SchoolAdmissionScoreMapper extends BaseMapper<SchoolAdmissionScore> {
    record Estimate(long scoreId, int scoreValue, String rankRange) {}

    @Select("""
        <script>
        SELECT score_id,score_value,CONCAT(first_rank,'–',last_rank) AS rank_range
        FROM admission_rank_estimate WHERE dataset=#{dataset} AND score_id IN
        <foreach collection="ids" item="id" open="(" separator="," close=")">#{id}</foreach>
        </script>
        """)
    List<Estimate> estimates(@Param("dataset") String dataset, @Param("ids") List<Long> ids);
}
