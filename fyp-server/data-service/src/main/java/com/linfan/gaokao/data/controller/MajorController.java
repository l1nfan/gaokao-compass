package com.linfan.gaokao.data.controller;

import com.linfan.gaokao.common.PageResult;
import com.linfan.gaokao.common.PageUtil;
import com.linfan.gaokao.common.Result;
import com.linfan.gaokao.data.dto.OptionVO;
import com.linfan.gaokao.data.service.MajorService;
import com.linfan.gaokao.data.service.PublicQueryCache;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/**
 * 专业查询接口（模块4）。
 */
@RestController
@RequestMapping("/api/data/major")
public class MajorController {

    private final MajorService majorService;

    private final PublicQueryCache cache;

    public MajorController(MajorService majorService, PublicQueryCache cache) {
        this.majorService = majorService;
        this.cache = cache;
    }

    /**
     * 专业分页检索（聚合：专业名 + 开设院校数 + 招生计划数）。
     */
    @GetMapping("/page")
    public Result<PageResult<Map<String, Object>>> page(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String province,
            @RequestParam(required = false) Integer examYear,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String batch,
            @RequestParam(required = false) String subjectRequirement,
            @RequestParam(required = false, defaultValue = "schoolCount") String sortBy,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long size) {
        Supplier<PageResult<Map<String, Object>>> query = () ->
                majorService.page(keyword, province, examYear, category, batch,
                        subjectRequirement, sortBy, PageUtil.page(page), PageUtil.size(size));
        return Result.ok(page > 2 || keyword != null ? query.get()
                : cache.get("major-page", PublicQueryCache.PAGE, query,
                        province, examYear, category, batch, subjectRequirement, sortBy, page, size));
    }

    /**
     * 某个专业在各院校的招生明细。
     */
    @GetMapping("/plans")
    public Result<PageResult<Map<String, Object>>> plans(
            @RequestParam(required = false) String majorName,
            @RequestParam(required = false) String majorKeyword,
            @RequestParam(required = false) String schoolName,
            @RequestParam(required = false) String schoolKeyword,
            @RequestParam(required = false) String province,
            @RequestParam(required = false) Integer examYear,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String batch,
            @RequestParam(required = false) String subjectRequirement,
            @RequestParam(defaultValue = "1") long page,
            @RequestParam(defaultValue = "20") long size) {
        return Result.ok(majorService.plans(majorName, majorKeyword, schoolName, schoolKeyword,
                province, examYear, category, batch, subjectRequirement, PageUtil.page(page), PageUtil.size(size)));
    }

    /**
     * 专业检索筛选器选项（随省份/年份动态变化）。
     */
    @GetMapping("/filters")
    public Result<Map<String, List<OptionVO>>> filters(
            @RequestParam(required = false) String province,
            @RequestParam(required = false) Integer examYear) {
        return Result.ok(cache.get("major-filters", PublicQueryCache.FILTERS,
                () -> majorService.filterOptions(province, examYear), province, examYear));
    }
}
