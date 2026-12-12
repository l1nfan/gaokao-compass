package com.linfan.gaokao.data.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.PageResult;
import com.linfan.gaokao.data.dto.OptionVO;
import com.linfan.gaokao.data.dto.UniversityListVO;
import com.linfan.gaokao.data.entity.MajorAdmissionScore;
import com.linfan.gaokao.data.entity.SchoolAdmissionScore;
import com.linfan.gaokao.data.entity.University;
import com.linfan.gaokao.data.mapper.MajorAdmissionScoreMapper;
import com.linfan.gaokao.data.mapper.SchoolAdmissionScoreMapper;
import com.linfan.gaokao.data.mapper.UniversityMapper;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 院校查询服务（模块3）。
 */
@Service
public class UniversityService {

    private final UniversityMapper universityMapper;
    private final SchoolAdmissionScoreMapper schoolScoreMapper;
    private final MajorAdmissionScoreMapper majorScoreMapper;

    public UniversityService(UniversityMapper universityMapper,
                             SchoolAdmissionScoreMapper schoolScoreMapper,
                             MajorAdmissionScoreMapper majorScoreMapper) {
        this.universityMapper = universityMapper;
        this.schoolScoreMapper = schoolScoreMapper;
        this.majorScoreMapper = majorScoreMapper;
    }

    /**
     * 院校分页检索。
     *
     * @param keyword    校名关键字（同时匹配更名后的新名称）
     * @param province   所在省
     * @param city       城市
     * @param schoolType 院校类型
     * @param ownership  办学性质
     * @param eduLevel   办学层次
     * @param is985      是否 985（null 表示不限）
     * @param is211      是否 211
     * @param isDoubleFirst 是否双一流
     * @param sortBy     排序方式：rank（默认，综合排名升序）/ name（校名）/ master（硕士点数降序）
     */
    public PageResult<UniversityListVO> page(String keyword, String province, String city,
                                             String schoolType, String ownership, String eduLevel,
                                             Integer is985, Integer is211, Integer isDoubleFirst,
                                             String sortBy, long page, long size) {
        LambdaQueryWrapper<University> wrapper = new LambdaQueryWrapper<>();
        if (StringUtils.hasText(keyword)) {
            final String kw = keyword.trim();
            wrapper.and(w -> w.like(University::getSchoolName, kw)
                    .or().like(University::getNewSchoolName, kw));
        }
        if (StringUtils.hasText(province)) {
            wrapper.eq(University::getProvince, province.trim());
        }
        if (StringUtils.hasText(city)) {
            wrapper.eq(University::getCity, city.trim());
        }
        if (StringUtils.hasText(schoolType)) {
            wrapper.eq(University::getSchoolType, schoolType.trim());
        }
        if (StringUtils.hasText(ownership)) {
            wrapper.eq(University::getOwnership, ownership.trim());
        }
        if (StringUtils.hasText(eduLevel)) {
            wrapper.eq(University::getEduLevel, eduLevel.trim());
        }
        if (is985 != null) {
            wrapper.eq(University::getIs985, is985);
        }
        if (is211 != null) {
            wrapper.eq(University::getIs211, is211);
        }
        if (isDoubleFirst != null) {
            wrapper.eq(University::getIsDoubleFirst, isDoubleFirst);
        }

        // 排序：排名为空的院校排在后面（MySQL 默认 NULL 排最前，需显式 IS NULL 排序）
        if ("name".equals(sortBy)) {
            wrapper.orderByAsc(University::getSchoolName).orderByAsc(University::getId);
        } else if ("master".equals(sortBy)) {
            wrapper.orderByDesc(University::getMasterPointCount).orderByAsc(University::getId);
        } else {
            // 使用 last 追加原始 ORDER BY，避免 LambdaQueryWrapper 无法表达 NULLS LAST
            wrapper.last("ORDER BY (rank_no IS NULL), rank_no ASC, id ASC");
        }

        Page<University> result = universityMapper.selectPage(new Page<>(page, size), wrapper);
        List<UniversityListVO> records = new ArrayList<>();
        for (University u : result.getRecords()) {
            UniversityListVO vo = new UniversityListVO();
            BeanUtils.copyProperties(u, vo);
            records.add(vo);
        }
        return PageResult.of(result.getTotal(), page, size, records);
    }

    /**
     * 院校详情。
     */
    public University detail(Long id) {
        University university = universityMapper.selectById(id);
        if (university == null) {
            throw new BizException("院校不存在");
        }
        return university;
    }

    /**
     * 院校历年录取数据（院校专业组粒度）。
     *
     * @param province 考生省份（必填，否则跨省数据混在一起没有参考意义）
     * @param category 科类
     * @param examYear 年份（null 表示全部年份）
     */
    public List<SchoolAdmissionScore> admissionScores(Long id, String province, String category,
                                                      Integer examYear) {
        University university = detail(id);
        if (!StringUtils.hasText(province)) {
            throw new BizException("请选择考生省份");
        }

        LambdaQueryWrapper<SchoolAdmissionScore> wrapper = new LambdaQueryWrapper<SchoolAdmissionScore>()
                .eq(SchoolAdmissionScore::getProvince, province.trim())
                .and(w -> w.eq(SchoolAdmissionScore::getSchoolName, university.getSchoolName())
                        .or().eq(SchoolAdmissionScore::getSchoolName, university.getNewSchoolName()));
        if (StringUtils.hasText(category)) {
            wrapper.eq(SchoolAdmissionScore::getCategory, category.trim());
        }
        if (examYear != null) {
            wrapper.eq(SchoolAdmissionScore::getExamYear, examYear);
        }
        wrapper.orderByDesc(SchoolAdmissionScore::getExamYear)
                .orderByDesc(SchoolAdmissionScore::getMinScore);
        var rows = schoolScoreMapper.selectList(wrapper);
        var missing = new LinkedHashMap<Long, SchoolAdmissionScore>();
        rows.stream().filter(r -> r.getMinRank() == null && r.getMinScore() != null)
                .forEach(r -> missing.put(r.getId(), r));
        if (!missing.isEmpty()) {
            for (var e : schoolScoreMapper.estimates("school_score", List.copyOf(missing.keySet()))) {
                var row = missing.get(e.scoreId());
                if (row.getMinScore() == e.scoreValue()) row.setEstimatedRankRange(e.rankRange());
            }
        }
        return rows;
    }

    /**
     * 院校各专业录取数据（专业粒度）。
     */
    public List<MajorAdmissionScore> majorScores(Long id, String province, String category,
                                                 Integer examYear) {
        University university = detail(id);
        if (!StringUtils.hasText(province)) {
            throw new BizException("请选择考生省份");
        }

        LambdaQueryWrapper<MajorAdmissionScore> wrapper = new LambdaQueryWrapper<MajorAdmissionScore>()
                .eq(MajorAdmissionScore::getProvince, province.trim())
                .and(w -> w.eq(MajorAdmissionScore::getSchoolName, university.getSchoolName())
                        .or().eq(MajorAdmissionScore::getSchoolName, university.getNewSchoolName()));
        if (StringUtils.hasText(category)) {
            wrapper.eq(MajorAdmissionScore::getCategory, category.trim());
        }
        if (examYear != null) {
            wrapper.eq(MajorAdmissionScore::getExamYear, examYear);
        }
        wrapper.orderByDesc(MajorAdmissionScore::getExamYear)
                .orderByDesc(MajorAdmissionScore::getMinScore);
        var rows = majorScoreMapper.selectList(wrapper);
        var missing = new LinkedHashMap<Long, MajorAdmissionScore>();
        rows.stream().filter(r -> r.getMinRank() == null && r.getMinScore() != null)
                .forEach(r -> missing.put(r.getId(), r));
        if (!missing.isEmpty()) {
            for (var e : schoolScoreMapper.estimates("major_score", List.copyOf(missing.keySet()))) {
                var row = missing.get(e.scoreId());
                if (row.getMinScore() == e.scoreValue()) row.setEstimatedRankRange(e.rankRange());
            }
        }
        return rows;
    }

    /**
     * 院校筛选器选项。
     */
    public Map<String, List<OptionVO>> filterOptions() {
        Map<String, List<OptionVO>> options = new LinkedHashMap<>();
        options.put("provinces", toOptions(universityMapper.selectProvinceOptions()));
        options.put("schoolTypes", toOptions(universityMapper.selectSchoolTypeOptions()));
        options.put("ownerships", toOptions(universityMapper.selectOwnershipOptions()));
        options.put("eduLevels", toOptions(universityMapper.selectEduLevelOptions()));
        return options;
    }

    private List<OptionVO> toOptions(List<Map<String, Object>> rows) {
        List<OptionVO> list = new ArrayList<>();
        for (Map<String, Object> row : rows) {
            Object value = row.get("value");
            Object count = row.get("count");
            list.add(new OptionVO(value == null ? null : String.valueOf(value),
                    count == null ? null : ((Number) count).longValue()));
        }
        return list;
    }
}
