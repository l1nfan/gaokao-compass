package com.linfan.gaokao.data.controller;

import com.linfan.gaokao.common.PageResult;
import com.linfan.gaokao.common.PageUtil;
import com.linfan.gaokao.common.Result;
import com.linfan.gaokao.data.dto.OptionVO;
import com.linfan.gaokao.data.dto.UniversityListVO;
import com.linfan.gaokao.data.entity.MajorAdmissionScore;
import com.linfan.gaokao.data.entity.SchoolAdmissionScore;
import com.linfan.gaokao.data.entity.University;
import com.linfan.gaokao.data.service.UniversityService;
import com.linfan.gaokao.data.service.PublicQueryCache;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 院校查询接口（模块3）。
 */
@RestController
@RequestMapping("/api/data/university")
public class UniversityController {

    private final UniversityService universityService;

    private final PublicQueryCache cache;

    public UniversityController(UniversityService universityService, PublicQueryCache cache) {
        this.universityService = universityService;
        this.cache = cache;
    }

    /**
     * 院校分页检索。
     */
    @GetMapping("/page")
    public Result<PageResult<UniversityListVO>> page(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String province,
            @RequestParam(required = false) String city,
            @RequestParam(required = false) String schoolType,
            @RequestParam(required = false) String ownership,
            @RequestParam(required = false) String eduLevel,
            @RequestParam(required = false) Integer is985,
            @RequestParam(required = false) Integer is211,
            @RequestParam(required = false) Integer isDoubleFirst,
            @RequestParam(required = false, defaultValue = "rank") String sortBy,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long size) {
        return Result.ok(universityService.page(keyword, province, city, schoolType, ownership,
                eduLevel, is985, is211, isDoubleFirst, sortBy, PageUtil.page(page), PageUtil.size(size)));
    }

    /**
     * 院校详情。
     */
    @GetMapping("/{id}")
    public Result<University> detail(@PathVariable("id") Long id) {
        return Result.ok(universityService.detail(id));
    }

    /**
     * 院校历年录取（院校专业组粒度）。
     */
    @GetMapping("/{id}/scores")
    public Result<List<SchoolAdmissionScore>> scores(
            @PathVariable("id") Long id,
            @RequestParam String province,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) Integer examYear) {
        return Result.ok(universityService.admissionScores(id, province, category, examYear));
    }

    /**
     * 院校各专业录取（专业粒度）。
     */
    @GetMapping("/{id}/major-scores")
    public Result<List<MajorAdmissionScore>> majorScores(
            @PathVariable("id") Long id,
            @RequestParam String province,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) Integer examYear) {
        return Result.ok(universityService.majorScores(id, province, category, examYear));
    }

    /**
     * 院校筛选器选项。
     */
    @GetMapping("/filters")
    public Result<Map<String, List<OptionVO>>> filters() {
        return Result.ok(cache.get("university-filters", PublicQueryCache.FILTERS, universityService::filterOptions));
    }
}
