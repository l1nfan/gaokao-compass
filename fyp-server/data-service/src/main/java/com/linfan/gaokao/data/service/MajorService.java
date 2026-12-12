package com.linfan.gaokao.data.service;

import com.linfan.gaokao.common.PageResult;
import com.linfan.gaokao.data.dto.OptionVO;
import com.linfan.gaokao.data.mapper.EnrollmentPlanMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 专业查询服务（模块4）。
 *
 * 专业目录没有独立字典表，由招生计划表聚合得到。
 */
@Service
public class MajorService {

    private final EnrollmentPlanMapper enrollmentPlanMapper;

    public MajorService(EnrollmentPlanMapper enrollmentPlanMapper) {
        this.enrollmentPlanMapper = enrollmentPlanMapper;
    }

    /**
     * 专业分页检索（聚合）。
     *
     * 无筛选条件（只有关键字）时走 major_stats 预聚合表，避免在 329 万行明细上做全表分组；
     * 带省份/年份/科类/批次/选科条件时走明细表实时聚合（条件已由索引缩小范围）。
     *
     * @param sortBy schoolCount（默认）/ planTotal / majorName
     */
    public PageResult<Map<String, Object>> page(String keyword, String province, Integer examYear,
                                                String category, String batch,
                                                String subjectRequirement, String sortBy,
                                                long page, long size) {
        String p = trim(province);
        String c = trim(category);
        String b = trim(batch);
        String sr = trim(subjectRequirement);
        String kw = trim(keyword);
        long offset = (page - 1) * size;

        boolean noScopeFilter = p == null && examYear == null && c == null && b == null && sr == null;
        List<Map<String, Object>> records;
        long total;
        if (noScopeFilter) {
            records = enrollmentPlanMapper.selectMajorStatsPage(kw, sortBy, offset, size);
            total = enrollmentPlanMapper.countMajorStats(kw);
        } else {
            records = enrollmentPlanMapper.selectMajorPage(p, examYear, c, b, sr, kw, sortBy, offset, size);
            total = enrollmentPlanMapper.countMajors(p, examYear, c, b, sr, kw);
        }
        return PageResult.of(total, page, size, records);
    }

    /**
     * 某个专业在各院校的招生明细。
     */
    public PageResult<Map<String, Object>> plans(String majorName, String majorKeyword,
                                                 String schoolName, String schoolKeyword,
                                                 String province, Integer examYear,
                                                 String category, String batch, String subjectRequirement,
                                                 long page, long size) {
        if (!StringUtils.hasText(majorName) && !StringUtils.hasText(schoolName)
                && !StringUtils.hasText(schoolKeyword) && !StringUtils.hasText(majorKeyword)) {
            throw new com.linfan.gaokao.common.BizException("请填写院校名称或专业名称");
        }
        var filter = new EnrollmentPlanMapper.PlanFilter(trim(majorName), trim(majorKeyword), trim(schoolName),
                trim(schoolKeyword), trim(province), examYear, trim(category), trim(batch),
                trim(subjectRequirement), (page - 1) * size, size);
        List<Map<String, Object>> records = enrollmentPlanMapper.selectMajorPlans(filter);
        long total = enrollmentPlanMapper.countMajorPlans(filter);
        return PageResult.of(total, page, size, records);
    }

    /**
     * 专业检索的筛选器选项。
     *
     * 选科要求、批次随省份/年份变化，因此按当前筛选条件动态返回。
     */
    public Map<String, List<OptionVO>> filterOptions(String province, Integer examYear) {
        String p = trim(province);
        Map<String, List<OptionVO>> options = new LinkedHashMap<>();
        options.put("provinces", toOptions(enrollmentPlanMapper.selectProvinceOptions()));
        options.put("years", toOptions(enrollmentPlanMapper.selectYearOptions()));
        options.put("categories", toOptions(enrollmentPlanMapper.selectCategoryOptions(p, examYear)));
        options.put("batches", toOptions(enrollmentPlanMapper.selectBatchOptions(p, examYear)));
        options.put("subjectRequirements",
                toOptions(enrollmentPlanMapper.selectSubjectRequirementOptions(p, examYear)));
        return options;
    }

    private String trim(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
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
