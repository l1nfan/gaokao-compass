package com.linfan.gaokao.analysis.controller;

import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.Result;
import com.linfan.gaokao.common.UserContext;
import com.linfan.gaokao.analysis.service.AdminDataService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

/**
 * 管理后台-数据统计/参数配置/数据维护接口（模块10）。
 */
@RestController
@RequestMapping("/api/data/admin")
public class AdminDataController {

    private final AdminDataService adminDataService;

    public AdminDataController(AdminDataService adminDataService) {
        this.adminDataService = adminDataService;
    }

    /**
     * 数据总览：各表行数与覆盖范围。
     */
    @GetMapping("/stats")
    public Result<Map<String, Object>> stats() {
        requireAdmin();
        return Result.ok(adminDataService.stats());
    }

    /**
     * 录取趋势数据（ECharts 可视化用）。
     */
    @GetMapping("/trend")
    public Result<Map<String, Object>> trend(@RequestParam String province,
                                             @RequestParam String category) {
        requireAdmin();
        return Result.ok(adminDataService.trend(province, category));
    }

    /**
     * 趋势筛选器选项（按省份返回实际存在的科类/年份，避免选到无数据组合）。
     */
    @GetMapping("/trend/options")
    public Result<Map<String, Object>> trendOptions(@RequestParam(required = false) String province) {
        requireAdmin();
        return Result.ok(adminDataService.trendOptions(province));
    }

    /**
     * 数据导入状态。
     */
    @GetMapping("/import/status")
    public Result<Map<String, Object>> importStatus() {
        requireAdmin();
        return Result.ok(adminDataService.importStatus());
    }

    @GetMapping("/import/coverage")
    public Result<List<Map<String, Object>>> coverage(@RequestParam String province, @RequestParam int examYear) {
        requireAdmin();
        return Result.ok(adminDataService.batchCoverage(province, examYear));
    }

    /**
     * 重建专业聚合统计表（数据导入/去重后使用）。
     */
    @PostMapping("/refresh-major-stats")
    public Result<Map<String, Object>> refreshMajorStats() {
        requireAdmin();
        return Result.ok(adminDataService.refreshMajorStats());
    }

    /**
     * 系统参数列表。
     */
    @GetMapping("/configs")
    public Result<List<Map<String, Object>>> configs() {
        requireAdmin();
        return Result.ok(adminDataService.configs());
    }

    /**
     * 批量更新系统参数。
     */
    @PutMapping("/configs")
    public Result<List<Map<String, Object>>> updateConfigs(@RequestBody List<Map<String, String>> items) {
        requireAdmin();
        return Result.ok(adminDataService.updateConfigs(items));
    }

    private void requireAdmin() {
        if (!UserContext.isAdmin()) {
            throw new BizException("仅管理员可访问该接口");
        }
    }
}
