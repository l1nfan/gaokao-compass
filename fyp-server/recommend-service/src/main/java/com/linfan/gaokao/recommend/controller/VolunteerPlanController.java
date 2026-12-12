package com.linfan.gaokao.recommend.controller;

import com.linfan.gaokao.common.Result;
import com.linfan.gaokao.recommend.dto.ItemRequest;
import com.linfan.gaokao.recommend.dto.PlanOptimization;
import com.linfan.gaokao.recommend.dto.PlanRequest;
import com.linfan.gaokao.recommend.dto.SortRequest;
import com.linfan.gaokao.recommend.service.VolunteerPlanService;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
/**
 * 志愿模拟填报接口（模块6）。
 */
@RestController
@RequestMapping("/api/recommend/plan")
public class VolunteerPlanController {

    private final VolunteerPlanService volunteerPlanService;

    public VolunteerPlanController(VolunteerPlanService volunteerPlanService) {
        this.volunteerPlanService = volunteerPlanService;
    }

    /**
     * 我的方案列表（含志愿数量与冲稳保统计）。
     */
    @GetMapping("")
    public Result<List<Map<String, Object>>> list() {
        return Result.ok(volunteerPlanService.list());
    }

    /**
     * 新建方案。
     */
    @PostMapping("")
    public Result<Map<String, Object>> create(@Valid @RequestBody PlanRequest request) {
        return Result.ok(volunteerPlanService.create(request));
    }

    /**
     * 方案详情（含志愿项、冲稳保统计与风险提示）。
     */
    @GetMapping("/{id}")
    public Result<Map<String, Object>> detail(@PathVariable("id") Long id) {
        return Result.ok(volunteerPlanService.detail(id));
    }

    @GetMapping("/{id}/optimization")
    public Result<PlanOptimization> previewOptimization(@PathVariable("id") Long id,
            @RequestParam(value = "refresh", defaultValue = "false") boolean refresh) {
        return Result.ok(volunteerPlanService.previewOptimization(id, refresh));
    }

    @PostMapping("/{id}/optimization")
    public Result<Map<String, Object>> applyOptimization(@PathVariable("id") Long id,
            @Valid @RequestBody PlanOptimization.Apply request) {
        return Result.ok(volunteerPlanService.applyOptimization(id, request.fingerprint()));
    }

    /**
     * 更新方案基本信息；分数/位次等变化会重新评估全部志愿。
     */
    @PutMapping("/{id}")
    public Result<Map<String, Object>> update(@PathVariable("id") Long id,
                                              @Valid @RequestBody PlanRequest request) {
        return Result.ok(volunteerPlanService.update(id, request));
    }

    /**
     * 删除方案（草稿）。
     */
    @DeleteMapping("/{id}")
    public Result<Void> delete(@PathVariable("id") Long id) {
        volunteerPlanService.delete(id);
        return Result.ok(null);
    }

    /**
     * 只读分享信息（是否已分享、分享码等）。
     */
    @GetMapping("/{id}/share")
    public Result<Map<String, Object>> shareInfo(@PathVariable("id") Long id) {
        return Result.ok(volunteerPlanService.shareInfo(id));
    }

    /**
     * 生成（或复用）方案只读分享码。
     */
    @PostMapping("/{id}/share")
    public Result<Map<String, Object>> createShare(@PathVariable("id") Long id) {
        return Result.ok(volunteerPlanService.createShare(id));
    }

    /**
     * 取消分享（分享码立即失效）。
     */
    @DeleteMapping("/{id}/share")
    public Result<Void> revokeShare(@PathVariable("id") Long id) {
        volunteerPlanService.revokeShare(id);
        return Result.ok(null);
    }

    /**
     * 复制方案（含全部志愿项，生成新草稿）。
     */
    @PostMapping("/{id}/duplicate")
    public Result<Map<String, Object>> duplicate(@PathVariable("id") Long id) {
        return Result.ok(volunteerPlanService.duplicate(id));
    }

    /**
     * 考生确认模拟方案，确认后只读。
     */
    @PostMapping("/{id}/submit")
    public Result<Map<String, Object>> submit(@PathVariable("id") Long id) {
        return Result.ok(volunteerPlanService.submit(id));
    }

    /**
     * 添加志愿项（自动评估录取概率与冲稳保分档）。
     */
    @PostMapping("/{id}/item")
    public Result<Map<String, Object>> createItem(@PathVariable("id") Long id,
                                                  @Valid @RequestBody ItemRequest request) {
        return Result.ok(volunteerPlanService.createItem(id, request));
    }

    /**
     * 修改志愿项（重新评估概率）。
     */
    @PutMapping("/{id}/item/{itemId}")
    public Result<Map<String, Object>> updateItem(@PathVariable("id") Long id,
                                                  @PathVariable("itemId") Long itemId,
                                                  @Valid @RequestBody ItemRequest request) {
        return Result.ok(volunteerPlanService.updateItem(id, itemId, request));
    }

    /**
     * 删除志愿项（自动重排序号）。
     */
    @DeleteMapping("/{id}/item/{itemId}")
    public Result<Map<String, Object>> deleteItem(@PathVariable("id") Long id,
                                                  @PathVariable("itemId") Long itemId) {
        return Result.ok(volunteerPlanService.deleteItem(id, itemId));
    }

    /**
     * 调整志愿顺序（拖拽后提交完整顺序）。
     */
    @PostMapping("/{id}/sort")
    public Result<Map<String, Object>> sort(@PathVariable("id") Long id,
                                            @RequestBody SortRequest request) {
        return Result.ok(volunteerPlanService.reorder(id, request));
    }

    /**
     * 重新评估方案内全部志愿。
     */
    @PostMapping("/{id}/recompute")
    public Result<Map<String, Object>> recompute(@PathVariable("id") Long id) {
        return Result.ok(volunteerPlanService.recompute(id));
    }

    /**
     * 方案整体风险评估（各志愿概率 + 风险等级 + 顺序检查）。
     */
    @GetMapping("/{id}/assessment")
    public Result<Map<String, Object>> assessment(@PathVariable("id") Long id) {
        return Result.ok(volunteerPlanService.assessment(id));
    }

    /**
     * 多方案横向对比。
     *
     * 示例：/api/recommend/plan/compare?ids=1,2,3
     */
    @GetMapping("/compare")
    public Result<Map<String, Object>> compare(@RequestParam("ids") String ids) {
        List<Long> planIds = new ArrayList<>();
        for (String part : ids.split(",")) {
            if (!part.isBlank()) {
                try {
                    planIds.add(Long.parseLong(part.trim()));
                } catch (NumberFormatException e) {
                    throw new com.linfan.gaokao.common.BizException("方案 id 参数不合法: " + part);
                }
            }
        }
        return Result.ok(volunteerPlanService.compare(planIds));
    }

    /**
     * 家长：已绑定的考生列表（模块9 家长只读查看）。
     */
    @GetMapping("/children")
    public Result<List<Map<String, Object>>> children() {
        return Result.ok(volunteerPlanService.children());
    }

    /**
     * 家长：只读查看某个已绑定考生的方案列表。
     */
    @GetMapping("/student/{studentUserId}")
    public Result<List<Map<String, Object>>> studentPlans(@PathVariable("studentUserId") Long studentUserId) {
        return Result.ok(volunteerPlanService.studentPlans(studentUserId));
    }

    /**
     * 家长：只读查看考生方案详情。
     */
    @GetMapping("/student/{studentUserId}/{planId}")
    public Result<Map<String, Object>> studentPlanDetail(@PathVariable("studentUserId") Long studentUserId,
                                                         @PathVariable("planId") Long planId) {
        return Result.ok(volunteerPlanService.studentPlanDetail(studentUserId, planId));
    }

    /**
     * 家长：只读查看考生方案评估。
     */
    @GetMapping("/student/{studentUserId}/{planId}/assessment")
    public Result<Map<String, Object>> studentPlanAssessment(@PathVariable("studentUserId") Long studentUserId,
                                                             @PathVariable("planId") Long planId) {
        return Result.ok(volunteerPlanService.studentPlanAssessment(studentUserId, planId));
    }

    /**
     * 家长：导出考生方案 CSV（只读）。
     */
    @GetMapping("/student/{studentUserId}/{planId}/export")
    public ResponseEntity<byte[]> studentPlanExport(@PathVariable("studentUserId") Long studentUserId,
                                                    @PathVariable("planId") Long planId) {
        String csv = volunteerPlanService.studentPlanExportCsv(studentUserId, planId);
        byte[] bytes = csv.getBytes(StandardCharsets.UTF_8);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "csv", StandardCharsets.UTF_8));
        headers.set(HttpHeaders.CONTENT_DISPOSITION,
                "attachment; filename=student-volunteer-plan-" + planId + ".csv");
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    /**
     * 导出方案为 PDF 文件（后端 PDFBox 生成）。
     */
    @GetMapping("/{id}/export/pdf")
    public ResponseEntity<byte[]> exportPdf(@PathVariable("id") Long id) {
        byte[] bytes = volunteerPlanService.exportPdf(id);
        return pdfResponse(bytes, "volunteer-plan-" + id + ".pdf");
    }

    /**
     * 家长导出已绑定考生方案 PDF（只读）。
     */
    @GetMapping("/student/{studentUserId}/{planId}/export/pdf")
    public ResponseEntity<byte[]> exportStudentPlanPdf(@PathVariable("studentUserId") Long studentUserId,
                                                       @PathVariable("planId") Long planId) {
        byte[] bytes = volunteerPlanService.studentPlanExportPdf(studentUserId, planId);
        return pdfResponse(bytes, "student-volunteer-plan-" + planId + ".pdf");
    }

    /**
     * 导出方案志愿表为 CSV（Excel 可直接打开；PDF 由前端打印功能生成）。
     */
    @GetMapping("/{id}/export")
    public ResponseEntity<byte[]> export(@PathVariable("id") Long id) {
        String csv = volunteerPlanService.exportCsv(id);
        byte[] bytes = csv.getBytes(StandardCharsets.UTF_8);
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(new MediaType("text", "csv", StandardCharsets.UTF_8));
        headers.set(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=volunteer-plan-" + id + ".csv");
        return ResponseEntity.ok().headers(headers).body(bytes);
    }

    private ResponseEntity<byte[]> pdfResponse(byte[] bytes, String filename) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_PDF);
        headers.set(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=" + filename);
        return ResponseEntity.ok().headers(headers).body(bytes);
    }
}
