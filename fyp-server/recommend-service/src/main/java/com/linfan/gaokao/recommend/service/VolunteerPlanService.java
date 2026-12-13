package com.linfan.gaokao.recommend.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.Constants;
import com.linfan.gaokao.common.UserContext;
import com.linfan.gaokao.recommend.dto.ItemRequest;
import com.linfan.gaokao.recommend.dto.PlanOptimization;
import com.linfan.gaokao.recommend.dto.PlanRequest;
import com.linfan.gaokao.recommend.dto.PlanContext;
import com.linfan.gaokao.recommend.dto.ProbabilityRequest;
import com.linfan.gaokao.recommend.dto.SharedItem;
import com.linfan.gaokao.recommend.dto.SortRequest;
import com.linfan.gaokao.recommend.entity.VolunteerItem;
import com.linfan.gaokao.recommend.entity.VolunteerPlan;
import com.linfan.gaokao.recommend.mapper.ParentBindingMapper;
import com.linfan.gaokao.recommend.mapper.ProfileDataMapper;
import com.linfan.gaokao.recommend.mapper.VolunteerItemMapper;
import com.linfan.gaokao.recommend.mapper.VolunteerPlanMapper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * 志愿模拟填报服务（模块6）。
 *
 * 方案与志愿项均按当前登录用户隔离；家长可创建/编辑自己的草稿方案，
 * 但只有考生可以确认提交（status=CONFIRMED）。每个志愿项在增改/重算时
 * 调用概率内核（模块7）写入录取概率与冲稳保分档。
 */
@Service
public class VolunteerPlanService {

    private static final String STATUS_DRAFT = "DRAFT";
    private static final String STATUS_CONFIRMED = "CONFIRMED";
    /** 分享码字符集，去掉 0/O/1/I 等易混淆字符 */
    private static final String SHARE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private static final SecureRandom SHARE_RANDOM = new SecureRandom();
    private static final int SHARE_VALID_DAYS = 30;
    private static final ObjectWriter SNAPSHOT = new ObjectMapper().findAndRegisterModules()
            .writer(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS);

    private final VolunteerPlanMapper planMapper;
    private final VolunteerItemMapper itemMapper;
    private final ProbabilityService probabilityService;
    private final RankConverter rankConverter;
    private final ParentBindingMapper parentBindingMapper;
    private final ProfileDataMapper profileMapper;
    private final PlanPdfService planPdfService;

    public VolunteerPlanService(VolunteerPlanMapper planMapper, VolunteerItemMapper itemMapper,
                                ProbabilityService probabilityService, RankConverter rankConverter,
                                ParentBindingMapper parentBindingMapper, ProfileDataMapper profileMapper,
                                PlanPdfService planPdfService) {
        this.planMapper = planMapper;
        this.itemMapper = itemMapper;
        this.probabilityService = probabilityService;
        this.rankConverter = rankConverter;
        this.parentBindingMapper = parentBindingMapper;
        this.profileMapper = profileMapper;
        this.planPdfService = planPdfService;
    }

    /* ===================== 方案 ===================== */

    public List<Map<String, Object>> list() {
        Long userId = currentUserId();
        List<VolunteerPlan> plans = planMapper.selectList(new LambdaQueryWrapper<VolunteerPlan>()
                .eq(VolunteerPlan::getUserId, userId)
                .orderByDesc(VolunteerPlan::getUpdatedAt));
        List<Map<String, Object>> result = new ArrayList<>();
        if (plans.isEmpty()) {
            return result;
        }
        List<Long> planIds = plans.stream().map(VolunteerPlan::getId).collect(Collectors.toList());
        List<VolunteerItem> allItems = itemMapper.selectList(new LambdaQueryWrapper<VolunteerItem>()
                .in(VolunteerItem::getPlanId, planIds));
        Map<Long, List<VolunteerItem>> grouped = allItems.stream()
                .collect(Collectors.groupingBy(VolunteerItem::getPlanId));
        for (VolunteerPlan plan : plans) {
            List<VolunteerItem> items = grouped.getOrDefault(plan.getId(), new ArrayList<>());
            Map<String, Object> map = planBasicMap(plan);
            Map<String, Object> gradient = gradient(items);
            map.put("itemCount", items.size());
            map.put("chongCount", gradient.get("chong"));
            map.put("wenCount", gradient.get("wen"));
            map.put("baoCount", gradient.get("bao"));
            map.put("riskLevel", gradient.get("riskLevel"));
            result.add(map);
        }
        return result;
    }

    public Map<String, Object> detail(Long planId) {
        return buildDetail(ownPlan(planId));
    }

    private Map<String, Object> buildDetail(VolunteerPlan plan) {
        List<VolunteerItem> items = listItems(plan.getId());
        Map<String, Object> map = planBasicMap(plan);
        map.put("items", items);
        map.put("gradient", gradient(items));
        return map;
    }

    @Transactional
    public Map<String, Object> create(PlanRequest request) {
        if (request == null || !StringUtils.hasText(request.getName())) {
            throw new BizException("方案名称不能为空");
        }
        VolunteerPlan plan = new VolunteerPlan();
        plan.setUserId(currentUserId());
        applyStudent(plan, request);
        plan.setSubjectChoice(trim(request.getSubjectChoice()));
        plan.setName(request.getName().trim());
        plan.setProvince(trim(request.getProvince()));
        plan.setExamYear(request.getExamYear());
        plan.setCategory(trim(request.getCategory()));
        plan.setScore(request.getScore());
        plan.setRankNo(request.getRankNo());
        plan.setStatus(STATUS_DRAFT);
        plan.setRemark(trim(request.getRemark()));
        normalizeScoreRank(plan);
        planMapper.insert(plan);
        if (request.getFirstItem() != null) {
            return createItem(plan.getId(), request.getFirstItem());
        }
        return detail(plan.getId());
    }

    @Transactional
    public Map<String, Object> update(Long planId, PlanRequest request) {
        VolunteerPlan plan = lockPlan(planId);
        ensureEditable(plan);
        if (request == null) {
            throw new BizException("参数不能为空");
        }
        if (request.getName() != null) {
            if (!StringUtils.hasText(request.getName())) {
                throw new BizException("方案名称不能为空");
            }
            plan.setName(request.getName().trim());
        }
        boolean scopeChanged = (request.getProvince() != null && !Objects.equals(trim(request.getProvince()), plan.getProvince()))
                || (request.getExamYear() != null && !request.getExamYear().equals(plan.getExamYear()))
                || (request.getCategory() != null && !Objects.equals(trim(request.getCategory()), plan.getCategory()));
        if (request.getProvince() != null) {
            plan.setProvince(trim(request.getProvince()));
        }
        if (request.getExamYear() != null) {
            plan.setExamYear(request.getExamYear());
        }
        if (request.getCategory() != null) {
            plan.setCategory(trim(request.getCategory()));
        }
        applyStudent(plan, request);
        if (request.getSubjectChoice() != null || scopeChanged) {
            plan.setSubjectChoice(trim(request.getSubjectChoice()));
        }
        if (request.hasGrades()) {
            plan.setScore(request.getScore());
            plan.setRankNo(request.getRankNo());
        } else if (scopeChanged) {
            plan.setRankNo(null);
        }
        if (request.getRemark() != null) {
            plan.setRemark(trim(request.getRemark()));
        }
        normalizeScoreRank(plan);
        // 考生分数/省份等变化后，重新评估全部志愿
        recomputeItems(plan);
        return detail(planId);
    }

    @Transactional
    public void delete(Long planId) {
        VolunteerPlan plan = lockPlan(planId);
        if (STATUS_CONFIRMED.equals(plan.getStatus())) {
            throw new BizException("已确认的方案不可删除");
        }
        itemMapper.delete(new LambdaQueryWrapper<VolunteerItem>().eq(VolunteerItem::getPlanId, planId));
        planMapper.deleteById(planId);
    }

    /**
     * 考生确认模拟志愿方案（家长无此权限）。
     */
    @Transactional
    public Map<String, Object> submit(Long planId) {
        if (!Constants.ROLE_STUDENT.equals(UserContext.getRole())) {
            throw new BizException("只有考生可以确认模拟志愿方案");
        }
        VolunteerPlan plan = lockPlan(planId);
        ensureEditable(plan);
        if (listItems(planId).isEmpty()) {
            throw new BizException("请先添加志愿项后再确认模拟方案");
        }
        normalizeScoreRank(plan);
        if (!completeScope(plan) || (plan.getScore() == null && plan.getRankNo() == null)) {
            throw new BizException("请填写省份、年份、科类和成绩后再确认模拟方案");
        }
        var items = recomputeItems(plan);
        for (var item : items) {
            if (!StringUtils.hasText(item.getSchoolName()) || !StringUtils.hasText(item.getMajorName())
                    || !StringUtils.hasText(item.getBatch())) {
                throw new BizException("请补全第 " + item.getSortOrder() + " 项的院校、专业和批次");
            }
            if ("MISMATCH".equals(item.getEligibility())) {
                throw new BizException("第 " + item.getSortOrder() + " 项选科不符合招生要求，请调整");
            }
        }
        plan.setStatus(STATUS_CONFIRMED);
        planMapper.updateById(plan);
        return detail(planId);
    }

    /* ===================== 志愿项 ===================== */

    @Transactional
    public Map<String, Object> createItem(Long planId, ItemRequest request) {
        VolunteerPlan plan = lockPlan(planId);
        ensureEditable(plan);
        boolean changedGrades = normalizeScoreRank(plan);
        verifyContext(plan, request == null ? null : request.getExpectedPlan());
        VolunteerItem item = new VolunteerItem();
        item.setPlanId(planId);
        fillItem(item, request);
        evaluatePlan(plan, item, changedGrades);
        if (isDuplicateItem(planId, item, null)) {
            throw new BizException("该院校专业已在志愿表中，请勿重复添加");
        }
        item.setSortOrder(nextSortOrder(planId));
        itemMapper.insert(item);
        return detail(planId);
    }

    @Transactional
    public Map<String, Object> updateItem(Long planId, Long itemId, ItemRequest request) {
        VolunteerPlan plan = lockPlan(planId);
        ensureEditable(plan);
        boolean changedGrades = normalizeScoreRank(plan);
        verifyContext(plan, request == null ? null : request.getExpectedPlan());
        VolunteerItem item = itemMapper.selectById(itemId);
        if (item == null || !planId.equals(item.getPlanId())) {
            throw new BizException("志愿项不存在");
        }
        fillItem(item, request);
        evaluatePlan(plan, item, changedGrades);
        if (isDuplicateItem(planId, item, itemId)) {
            throw new BizException("该院校专业已在志愿表中，请勿重复添加");
        }
        itemMapper.updateById(item);
        return detail(planId);
    }

    @Transactional
    public Map<String, Object> deleteItem(Long planId, Long itemId) {
        VolunteerPlan plan = lockPlan(planId);
        ensureEditable(plan);
        VolunteerItem item = itemMapper.selectById(itemId);
        if (item == null || !planId.equals(item.getPlanId())) {
            throw new BizException("志愿项不存在");
        }
        itemMapper.deleteById(itemId);
        normalizeSort(planId);
        return detail(planId);
    }

    /**
     * 调整志愿顺序（前端拖拽排序后提交完整 id 顺序）。
     */
    @Transactional
    public Map<String, Object> reorder(Long planId, SortRequest request) {
        VolunteerPlan plan = lockPlan(planId);
        ensureEditable(plan);
        List<VolunteerItem> items = listItems(planId);
        List<Long> itemIds = request == null ? null : request.getItemIds();
        if (itemIds == null || itemIds.size() != items.size()) {
            throw new BizException("志愿顺序参数不完整");
        }
        Set<Long> current = items.stream().map(VolunteerItem::getId).collect(Collectors.toSet());
        if (!current.equals(new HashSet<>(itemIds)) || new HashSet<>(itemIds).size() != itemIds.size()) {
            throw new BizException("志愿顺序参数与方案不匹配");
        }
        Map<Long, VolunteerItem> byId = items.stream()
                .collect(Collectors.toMap(VolunteerItem::getId, i -> i));
        int order = 1;
        for (Long id : itemIds) {
            VolunteerItem item = byId.get(id);
            item.setSortOrder(order++);
            itemMapper.updateById(item);
        }
        return detail(planId);
    }

    /**
     * 重新评估方案内全部志愿的录取概率（分数/位次变化后调用）。
     */
    @Transactional
    public Map<String, Object> recompute(Long planId) {
        VolunteerPlan plan = lockPlan(planId);
        boolean confirmed = STATUS_CONFIRMED.equals(plan.getStatus());
        if (confirmed) {
            // 已确认方案只刷新评估结果，不修改成绩、顺序或志愿内容，缺失的招生标识按目录补齐。
            recomputeItems(plan, true);
        } else {
            ensureEditable(plan);
            normalizeScoreRank(plan);
            recomputeItems(plan, false);
        }
        return detail(planId);
    }

    /** 与推荐、单项评估共用同一套成绩换算规则。 */
    private boolean normalizeScoreRank(VolunteerPlan plan) {
        RankConverter.ScoreRank resolved = rankConverter.resolve(plan.getProvince(), plan.getExamYear(),
                plan.getCategory(), plan.getScore(), plan.getRankNo());
        boolean changed = !Objects.equals(resolved.score(), plan.getScore())
                || !Objects.equals(resolved.rank(), plan.getRankNo());
        plan.setScore(resolved.score());
        plan.setRankNo(resolved.rank());
        return changed;
    }

    /**
     * 方案只读分享信息（仅方案所有者可查看/生成/取消）。
     */
    public Map<String, Object> shareInfo(Long planId) {
        VolunteerPlan plan = ownPlan(planId);
        return shareMap(plan);
    }

    /**
     * 生成（或复用）方案只读分享码。分享内容只包含方案基本信息、志愿项与概率，不包含账号/联系方式。
     */
    @Transactional
    public Map<String, Object> createShare(Long planId) {
        VolunteerPlan plan = lockPlan(planId);
        boolean expired = isShareExpired(plan);
        if (!StringUtils.hasText(plan.getShareCode()) || expired) {
            plan.setShareCode(generateUniqueShareCode());
            plan.setShareCreatedAt(LocalDateTime.now());
            planMapper.updateById(plan);
        }
        return shareMap(plan);
    }

    /**
     * 取消分享：分享码立即失效。
     */
    @Transactional
    public void revokeShare(Long planId) {
        VolunteerPlan plan = lockPlan(planId);
        // MyBatis-Plus updateById 默认忽略 null 字段，这里用 UpdateWrapper 显式置空
        planMapper.update(null, new LambdaUpdateWrapper<VolunteerPlan>()
                .eq(VolunteerPlan::getId, plan.getId())
                .set(VolunteerPlan::getShareCode, null)
                .set(VolunteerPlan::getShareCreatedAt, null));
    }

    /**
     * 公开的只读方案视图（无需登录，凭分享码访问）。
     * 不返回所属用户的 ID、用户名或邮箱。
     */
    public Map<String, Object> sharedPlan(String shareCode) {
        if (!StringUtils.hasText(shareCode)) {
            throw new BizException("分享码不能为空");
        }
        VolunteerPlan plan = planMapper.selectOne(new LambdaQueryWrapper<VolunteerPlan>()
                .eq(VolunteerPlan::getShareCode, shareCode.trim()));
        if (plan == null) {
            throw new BizException("分享码无效或分享已取消");
        }
        if (isShareExpired(plan)) {
            throw new BizException("分享码已过期，请让方案所有者重新生成");
        }
        List<VolunteerItem> items = listItems(plan.getId());
        Map<String, Object> assessment = buildAssessment(plan, items);
        assessment.remove("planId");
        assessment.put("items", items.stream().map(SharedItem::from).toList());
        assessment.put("shared", true);
        assessment.put("readOnly", true);
        assessment.put("shareCode", plan.getShareCode());
        assessment.put("sharedAt", plan.getShareCreatedAt());
        assessment.put("expiresAt", shareExpireAt(plan));
        assessment.put("note", "该页面为方案只读分享，数据仅供志愿填报参考");
        return assessment;
    }

    /**
     * 导出方案为 PDF（后端 PDFBox 生成，使用中文字体嵌入）。
     */
    public byte[] exportPdf(Long planId) {
        VolunteerPlan plan = ownPlan(planId);
        return planPdfService.export(plan, listItems(planId), buildAssessment(plan));
    }

    /**
     * 家长导出已绑定考生方案 PDF（只读）。
     */
    public byte[] studentPlanExportPdf(Long studentUserId, Long planId) {
        VolunteerPlan plan = requireBoundStudentPlan(studentUserId, planId);
        return planPdfService.export(plan, listItems(planId), buildAssessment(plan));
    }

    /**
     * 复制方案（含全部志愿项，生成一个新的草稿）；已确认方案也可复制用于调整。
     */
    @Transactional
    public Map<String, Object> duplicate(Long planId) {
        VolunteerPlan source = lockPlan(planId);
        VolunteerPlan copy = draftFrom(source, "（副本）");
        planMapper.insert(copy);
        for (var sourceItem : listItems(planId)) {
            var item = itemFrom(sourceItem);
            item.setPlanId(copy.getId());
            itemMapper.insert(item);
        }
        return detail(copy.getId());
    }

    private VolunteerPlan draftFrom(VolunteerPlan source, String suffix) {
        VolunteerPlan copy = new VolunteerPlan();
        copy.setUserId(currentUserId());
        String name = source.getName();
        int end = Math.min(name.length(), 64 - suffix.length());
        if (end > 0 && Character.isHighSurrogate(name.charAt(end - 1))) end--;
        copy.setName(name.substring(0, end) + suffix);
        copy.setProvince(source.getProvince());
        copy.setExamYear(source.getExamYear());
        copy.setCategory(source.getCategory());
        copy.setScore(source.getScore());
        copy.setRankNo(source.getRankNo());
        copy.setStatus(STATUS_DRAFT);
        copy.setRemark(source.getRemark());
        copy.setStudentUserId(source.getStudentUserId());
        copy.setSubjectChoice(source.getSubjectChoice());
        copy.setDataVersion(source.getDataVersion());
        copy.setEvaluatedAt(source.getEvaluatedAt());
        copy.setModelVersion(source.getModelVersion());
        return copy;
    }

    private VolunteerItem itemFrom(VolunteerItem sourceItem) {
        VolunteerItem item = new VolunteerItem();
        item.setSortOrder(sourceItem.getSortOrder());
        item.setSchoolName(sourceItem.getSchoolName());
        item.setSchoolCode(sourceItem.getSchoolCode());
        item.setMajorName(sourceItem.getMajorName());
        item.setMajorGroup(sourceItem.getMajorGroup());
        item.setBatch(sourceItem.getBatch());
        item.setSubjectRequirement(sourceItem.getSubjectRequirement());
        item.setProbability(sourceItem.getProbability());
        item.setBucket(sourceItem.getBucket());
        item.setPredictedRank(sourceItem.getPredictedRank());
        item.setRemark(sourceItem.getRemark());
        item.setEligibility(sourceItem.getEligibility());
        item.setEligibilityNote(sourceItem.getEligibilityNote());
        item.setEvaluationReason(sourceItem.getEvaluationReason());
        item.setReferenceOnly(sourceItem.getReferenceOnly());
        item.setHistoryScope(sourceItem.getHistoryScope());
        item.setMajorCode(sourceItem.getMajorCode());
        item.setEnrollType(sourceItem.getEnrollType());
        item.setMajorNote(sourceItem.getMajorNote());
        return item;
    }

    @Transactional(readOnly = true)
    public PlanOptimization previewOptimization(Long planId, boolean refresh) {
        var source = ownPlan(planId);
        return optimize(source, draftFrom(source, "（优化）"), refresh);
    }

    /** 确认时锁定原方案并重新选项，不能直接写入浏览器提交的名单、概率或志愿顺序。 */
    @Transactional
    public Map<String, Object> applyOptimization(Long planId, String fingerprint) {
        var source = lockPlan(planId);
        var copy = draftFrom(source, "（优化）");
        var preview = optimize(source, copy, true);
        if (fingerprint == null || !fingerprint.equals(preview.fingerprint())) {
            throw new BizException("方案、考生偏好或评估依据已变化，请重新预览");
        }
        copy.setDataVersion(preview.dataVersion());
        copy.setModelVersion(preview.modelVersion());
        copy.setEvaluatedAt(LocalDateTime.now());
        planMapper.insert(copy);
        for (var proposal : preview.proposals()) {
            var item = proposal.item();
            item.setPlanId(copy.getId());
            itemMapper.insert(item);
        }
        return detail(copy.getId());
    }

    private PlanOptimization optimize(VolunteerPlan source, VolunteerPlan draft, boolean refresh) {
        verifyContext(source, null);
        var original = listItems(source.getId());
        var settings = refresh ? probabilityService.freshSettings() : probabilityService.settings();
        String blocked = null;
        AdmissionCatalog catalog = null;
        if (original.isEmpty()) blocked = "请先添加志愿，系统会根据已有批次和专业寻找可补充的项目。";
        else if (!completeScope(draft)) blocked = "请先补全考试省份、年份和科类。";
        else {
            try {
                normalizeScoreRank(draft);
                if (draft.getRankNo() == null) blocked = "请先填写有效位次或有一分一段数据的成绩。";
                else {
                    catalog = refresh
                            ? probabilityService.freshCatalog(draft.getProvince(), draft.getExamYear(), draft.getCategory(), settings)
                            : probabilityService.catalog(draft.getProvince(), draft.getExamYear(), draft.getCategory(), settings);
                    if (catalog.referenceOnly || catalog.targets().isEmpty()) blocked = "没有可用的当年招生计划，暂不自动优化。";
                }
            } catch (BizException unavailable) {
                blocked = unavailable.getMessage();
            }
        }
        if (blocked != null) {
            var current = gradient(original);
            return new PlanOptimization(source.getId(), source.getName(), settings.modelVersion(), settings.dataVersion(),
                    settings.thresholdWen(), settings.thresholdBao(),
                    catalog == null ? null : catalog.coverage, current, current, List.of(), List.of(blocked), false, null);
        }
        var profile = profileMapper.selectByUserId(source.getStudentUserId() == null ? source.getUserId() : source.getStudentUserId());
        if (profile == null) profile = Map.of();
        var grade = new RankConverter.ScoreRank(draft.getScore(), draft.getRankNo());
        var choice = evaluationChoice(draft, profile);
        var evaluated = original.stream().map(this::itemFrom).toList();
        var scope = catalog;
        for (var item : evaluated) evaluate(draft, item, grade, scope, settings, null, choice, false);
        var before = gradient(evaluated);
        var notes = new ArrayList<String>();
        var proposals = new PlanOptimizer(evaluated, notes).propose(draft, profile, scope, settings,
                item -> evaluate(draft, item, grade, scope, settings, null, choice, false));
        if (choice.fromProfile()) notes.add("方案未填选科，本次按考生档案的选科核验。");
        boolean changed = proposals.stream().anyMatch(p -> !Objects.equals(p.previousOrder(), p.item().getSortOrder()));
        var after = proposals.isEmpty() ? before : gradient(proposals.stream().map(PlanOptimization.Proposal::item).toList());
        if (!changed && notes.isEmpty()) notes.add("梯度、院校分布和顺序已满足当前规则，无需生成新草稿。");
        if (!Objects.equals(draft.getScore(), source.getScore()) || !Objects.equals(draft.getRankNo(), source.getRankNo())) {
            notes.add("依据一分一段表，本次评估使用 " + draft.getScore() + " 分、位次 " + draft.getRankNo() + "，原方案成绩不变。");
        }
        if (!"COMPLETE".equals(scope.coverage)) notes.add("当年招生计划未确认完整，可能还有其他选择。");
        String fingerprint = changed ? fingerprint(source, original, profile, settings.modelVersion(),
                settings.dataVersion(), grade, scope.coverage, proposals, notes) : null;
        return new PlanOptimization(source.getId(), source.getName(), settings.modelVersion(), settings.dataVersion(),
                settings.thresholdWen(), settings.thresholdBao(),
                scope.coverage, before, after, proposals, notes, changed, fingerprint);
    }

    private String fingerprint(Object... values) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(SNAPSHOT.writeValueAsBytes(values));
            return HexFormat.of().formatHex(digest);
        } catch (JsonProcessingException | NoSuchAlgorithmException ex) {
            throw new IllegalStateException("生成方案预览指纹失败", ex);
        }
    }

    private Map<String, Object> shareMap(VolunteerPlan plan) {
        Map<String, Object> map = new LinkedHashMap<>();
        boolean expired = isShareExpired(plan);
        map.put("planId", plan.getId());
        map.put("planName", plan.getName());
        map.put("shareCode", plan.getShareCode());
        map.put("sharedAt", plan.getShareCreatedAt());
        map.put("expiresAt", shareExpireAt(plan));
        map.put("expired", expired);
        map.put("shareUrl", StringUtils.hasText(plan.getShareCode()) && !expired
                ? "/share/" + plan.getShareCode() : null);
        map.put("note", !StringUtils.hasText(plan.getShareCode())
                ? "尚未分享"
                : expired ? "分享已过期，请重新生成分享码" : "任何拿到分享码的人都可以只读查看该方案，有效期 " + SHARE_VALID_DAYS + " 天");
        return map;
    }

    private LocalDateTime shareExpireAt(VolunteerPlan plan) {
        return plan.getShareCreatedAt() == null ? null : plan.getShareCreatedAt().plusDays(SHARE_VALID_DAYS);
    }

    private boolean isShareExpired(VolunteerPlan plan) {
        return StringUtils.hasText(plan.getShareCode())
                && (plan.getShareCreatedAt() == null
                || plan.getShareCreatedAt().plusDays(SHARE_VALID_DAYS).isBefore(LocalDateTime.now()));
    }

    private String generateUniqueShareCode() {
        for (int attempt = 0; attempt < 20; attempt++) {
            StringBuilder sb = new StringBuilder(8);
            for (int i = 0; i < 8; i++) {
                sb.append(SHARE_CHARS.charAt(SHARE_RANDOM.nextInt(SHARE_CHARS.length())));
            }
            String code = sb.toString();
            Long count = planMapper.selectCount(new LambdaQueryWrapper<VolunteerPlan>()
                    .eq(VolunteerPlan::getShareCode, code));
            if (count == null || count == 0) {
                return code;
            }
        }
        throw new BizException("分享码生成失败，请重试");
    }

    /* ===================== 内部方法 ===================== */

    private void applyStudent(VolunteerPlan plan, PlanRequest request) {
        if (request.getStudentUserId() != null) {
            if (plan.getStudentUserId() != null && !plan.getStudentUserId().equals(request.getStudentUserId())) {
                throw new BizException("已选考生不能更换，请另建方案");
            }
            plan.setStudentUserId(request.getStudentUserId());
        }
        if (Constants.ROLE_PARENT.equals(UserContext.getRole()) || plan.getStudentUserId() != null) {
            requireBoundStudent(plan.getStudentUserId());
        }
    }

    private void verifyContext(VolunteerPlan plan, PlanContext expected) {
        if (Constants.ROLE_PARENT.equals(UserContext.getRole()) || plan.getStudentUserId() != null) {
            requireBoundStudent(plan.getStudentUserId());
        }
        if (expected == null) return; // 手动编辑草稿无需推荐上下文
        if (!Objects.equals(expected.province(), plan.getProvince())
                || !Objects.equals(expected.category(), plan.getCategory())
                || !Objects.equals(expected.examYear(), plan.getExamYear())
                || !Objects.equals(expected.studentUserId(), plan.getStudentUserId())
                || !Objects.equals(expected.score(), plan.getScore())
                || !Objects.equals(expected.rankNo(), plan.getRankNo())
                || !Eligibility.subjects(expected.subjectChoice()).equals(Eligibility.subjects(plan.getSubjectChoice()))) {
            throw new BizException("草稿的考生、成绩或选科与推荐条件不一致，请刷新或新建方案");
        }
    }

    private boolean completeScope(VolunteerPlan plan) {
        return StringUtils.hasText(plan.getProvince()) && StringUtils.hasText(plan.getCategory()) && plan.getExamYear() != null;
    }

    /** 一个事务内使用同一份参数和数据版本，避免新增后旧志愿仍按不同版本计分。 */
    private List<VolunteerItem> recomputeItems(VolunteerPlan plan) {
        return recomputeItems(plan, false);
    }

    private List<VolunteerItem> recomputeItems(VolunteerPlan plan, boolean fillBlanksOnly) {
        return evaluatePlan(plan, null, true, fillBlanksOnly);
    }

    private List<VolunteerItem> evaluatePlan(VolunteerPlan plan, VolunteerItem changed, boolean changedGrades) {
        return evaluatePlan(plan, changed, changedGrades, false);
    }

    private List<VolunteerItem> evaluatePlan(VolunteerPlan plan, VolunteerItem changed, boolean changedGrades,
                                             boolean fillBlanksOnly) {
        var settings = probabilityService.settings();
        var grade = new RankConverter.ScoreRank(plan.getScore(), plan.getRankNo());
        boolean refresh = changedGrades || !settings.modelVersion().equals(plan.getModelVersion())
                || !settings.dataVersion().equals(plan.getDataVersion());
        List<VolunteerItem> items = refresh ? listItems(plan.getId()) : List.of();
        AdmissionCatalog catalog = null;
        String reason = "请补全考试省份、年份和科类";
        if ((changed != null || !items.isEmpty()) && completeScope(plan)) {
            try {
                catalog = probabilityService.catalog(plan.getProvince(), plan.getExamYear(), plan.getCategory(), settings);
            } catch (BizException unavailable) {
                reason = unavailable.getMessage();
            }
        }
        var choice = catalog == null ? new SubjectChoice(null, false) : evaluationChoice(plan);
        // 已确认方案的评估读取失败时保留原有结果，不清空概率。
        if (fillBlanksOnly && catalog == null) return items;
        for (var item : items) {
            if (changed != null && Objects.equals(changed.getId(), item.getId())) continue;
            evaluate(plan, item, grade, catalog, settings, reason, choice, fillBlanksOnly);
            itemMapper.updateById(item);
        }
        if (changed != null) evaluate(plan, changed, grade, catalog, settings, reason, choice, fillBlanksOnly);
        boolean evaluated = catalog != null && grade.rank() != null;
        plan.setModelVersion(evaluated ? settings.modelVersion() : null);
        plan.setDataVersion(evaluated ? settings.dataVersion() : null);
        plan.setEvaluatedAt(evaluated ? LocalDateTime.now() : null);
        planMapper.updateById(plan);
        return items;
    }

    private record SubjectChoice(String value, boolean fromProfile) {}

    /** 方案未填选科时按考生档案的选科核验，但不写回方案。 */
    private SubjectChoice evaluationChoice(VolunteerPlan plan) {
        var profile = profileMapper.selectByUserId(plan.getStudentUserId() == null ? plan.getUserId() : plan.getStudentUserId());
        return evaluationChoice(plan, profile == null ? Map.of() : profile);
    }

    private static SubjectChoice evaluationChoice(VolunteerPlan plan, Map<String, Object> profile) {
        if (StringUtils.hasText(plan.getSubjectChoice())) {
            return new SubjectChoice(plan.getSubjectChoice().trim(), false);
        }
        String fallback = AdmissionCatalog.value(profile, "subjectChoice");
        return StringUtils.hasText(fallback) ? new SubjectChoice(fallback, true) : new SubjectChoice(null, false);
    }

    private void evaluate(VolunteerPlan plan, VolunteerItem item, RankConverter.ScoreRank grade,
                          AdmissionCatalog catalog, ModelConfigService.Settings settings, String reason,
                          SubjectChoice choice, boolean fillBlanksOnly) {
        item.setProbability(null);
        item.setBucket(null);
        item.setPredictedRank(null);
        item.setReferenceOnly(null);
        item.setHistoryScope(null);
        item.setEligibility("UNKNOWN");
        item.setEligibilityNote(null);
        if (catalog == null || !StringUtils.hasText(item.getMajorName())) {
            item.setEvaluationReason(catalog == null ? reason : "请补全专业");
            return;
        }
        ProbabilityRequest request = new ProbabilityRequest();
        request.setCategory(plan.getCategory());
        request.setExamYear(plan.getExamYear());
        request.setSubjectChoice(choice.value());
        request.setSchoolName(item.getSchoolName());
        request.setSchoolCode(item.getSchoolCode());
        request.setMajorName(item.getMajorName());
        request.setMajorGroup(item.getMajorGroup());
        request.setBatch(item.getBatch());
        request.setMajorCode(item.getMajorCode());
        request.setEnrollType(item.getEnrollType());
        request.setMajorNote(item.getMajorNote());
        var result = probabilityService.evaluate(request, grade, catalog, settings);
        item.setEligibility((String) result.get("eligibility"));
        item.setEligibilityNote((String) result.get("eligibilityNote"));
        if (choice.fromProfile() && StringUtils.hasText(item.getEligibilityNote())) {
            item.setEligibilityNote(item.getEligibilityNote() + "（方案未填选科，按考生档案选科核验）");
        }
        item.setHistoryScope((String) result.get("historyScope"));
        item.setReferenceOnly((Boolean) result.get("referenceOnly"));
        item.setEvaluationReason((String) result.get("reason"));
        if (result.get("historyScope") != null) {
            // 已确认方案只补空字段，不覆盖用户已确认的院校代码、专业组和批次。
            item.setBatch(mergeField(result.get("batch"), item.getBatch(), fillBlanksOnly));
            item.setMajorGroup(mergeField(result.get("majorGroup"), item.getMajorGroup(), fillBlanksOnly));
            item.setMajorCode(mergeField(result.get("majorCode"), item.getMajorCode(), fillBlanksOnly));
            item.setSchoolCode(mergeField(result.get("schoolCode"), item.getSchoolCode(), fillBlanksOnly));
            item.setEnrollType(mergeField(result.get("enrollType"), item.getEnrollType(), fillBlanksOnly));
            item.setMajorNote(mergeField(result.get("majorNote"), item.getMajorNote(), fillBlanksOnly));
            item.setSubjectRequirement(mergeField(result.get("subjectRequirement"),
                    item.getSubjectRequirement(), fillBlanksOnly));
        }
        if (Boolean.TRUE.equals(result.get("available"))) {
            item.setProbability(BigDecimal.valueOf(((Number) result.get("probability")).doubleValue())
                    .setScale(4, RoundingMode.HALF_UP));
            item.setBucket((String) result.get("bucket"));
            item.setPredictedRank((Integer) result.get("predictedRank"));
        }
    }

    private static String mergeField(Object incoming, String current, boolean fillBlanksOnly) {
        if (fillBlanksOnly && StringUtils.hasText(current)) return current;
        return incoming == null ? null : String.valueOf(incoming);
    }

    private void fillItem(VolunteerItem item, ItemRequest request) {
        if (request == null || !StringUtils.hasText(request.getSchoolName())) {
            throw new BizException("院校名称不能为空");
        }
        String school = request.getSchoolName().trim();
        if (!school.equals(item.getSchoolName()) || request.getSchoolCode() != null) {
            item.setSchoolCode(trim(request.getSchoolCode()));
        }
        item.setSchoolName(school);
        item.setMajorName(trim(request.getMajorName()));
        item.setMajorGroup(trim(request.getMajorGroup()));
        item.setMajorCode(trim(request.getMajorCode()));
        item.setEnrollType(trim(request.getEnrollType()));
        item.setMajorNote(trim(request.getMajorNote()));
        item.setBatch(trim(request.getBatch()));
        item.setSubjectRequirement(trim(request.getSubjectRequirement()));
        item.setRemark(trim(request.getRemark()));
    }

    /** 区分专业组、批次及不同招生项目和方向。 */
    private boolean isDuplicateItem(Long planId, VolunteerItem item, Long excludeItemId) {
        for (VolunteerItem existing : listItems(planId)) {
            if (excludeItemId != null && excludeItemId.equals(existing.getId())) {
                continue;
            }
            if (same(existing.getSchoolName(), item.getSchoolName())
                    && same(existing.getMajorName(), item.getMajorName())
                    && AdmissionCatalog.groupNumber(existing.getMajorGroup()).equals(AdmissionCatalog.groupNumber(item.getMajorGroup()))
                    && same(existing.getMajorCode(), item.getMajorCode())
                    && same(existing.getEnrollType(), item.getEnrollType())
                    && same(existing.getMajorNote(), item.getMajorNote())
                    && same(existing.getBatch(), item.getBatch())) {
                return true;
            }
        }
        return false;
    }

    private boolean same(String left, String right) {
        String a = left == null ? "" : left.trim();
        String b = right == null ? "" : right.trim();
        return a.equals(b);
    }

    private Map<String, Object> gradient(List<VolunteerItem> items) {
        int chong = 0;
        int wen = 0;
        int bao = 0;
        int unknown = 0;
        for (int i = 0; i < items.size(); i++) {
            String bucket = items.get(i).getBucket();
            if ("冲".equals(bucket)) {
                chong++;
            } else if ("稳".equals(bucket)) {
                wen++;
            } else if ("保".equals(bucket)) {
                bao++;
            } else {
                unknown++;
            }
        }
        int total = items.size();
        Map<String, Object> gradient = new LinkedHashMap<>();
        gradient.put("total", total);
        gradient.put("chong", chong);
        gradient.put("wen", wen);
        gradient.put("bao", bao);
        gradient.put("unknown", unknown);
        String riskLevel;
        List<String> tips = new ArrayList<>();
        if (total == 0) {
            riskLevel = "空方案";
            tips.add("请先添加志愿项，系统会自动评估每项的录取概率");
        } else if (items.stream().anyMatch(i -> "MISMATCH".equals(i.getEligibility()))) {
            riskLevel = "选科冲突";
            tips.add("请先调整与当年选科要求不符的志愿");
        } else if (unknown > 0) {
            riskLevel = "评估不完整";
            tips.add("尚有 " + unknown + " 项待评估，无法据此判断整体风险");
        } else if (bao == 0) {
            riskLevel = "高风险";
            tips.add("当前方案没有“保”档志愿，存在滑档风险，建议至少保留 1~2 个保底志愿");
        } else if (wen == 0) {
            riskLevel = "偏高";
            tips.add("当前方案缺少“稳”档志愿，建议补充 2~3 个与自身位次匹配的志愿");
        } else if (chong * 1.0 / total > 0.5) {
            riskLevel = "偏激进";
            tips.add("“冲”档志愿占比超过一半，建议压缩到 1/3 左右，增加稳、保志愿");
        } else if (bao < Math.max(1, total / 5)) {
            riskLevel = "保底不足";
            tips.add("“保”档志愿数量偏少，建议适当增加保底院校");
        } else {
            riskLevel = "均衡";
        }
        if (!orderFollowsGradient(items)) {
            tips.add("志愿顺序建议按“冲 → 稳 → 保”梯度排列，保底志愿尽量靠后");
        }
        if (total > 0 && total < 6) {
            tips.add("建议志愿数量不少于 6 个，以覆盖不同分数段的院校");
        }
        Map<String, Integer> bySchool = new LinkedHashMap<>();
        for (var item : items) {
            if (StringUtils.hasText(item.getSchoolName())) bySchool.merge(item.getSchoolName().trim(), 1, Integer::sum);
        }
        var largest = bySchool.entrySet().stream().max(Map.Entry.comparingByValue()).orElse(null);
        int maxCount = largest == null ? 0 : largest.getValue();
        gradient.put("schoolCount", bySchool.size());
        gradient.put("largestSchool", largest == null ? null : largest.getKey());
        gradient.put("maxSchoolCount", maxCount);
        gradient.put("maxSchoolSharePercent", total == 0 ? 0 : Math.round(1000.0 * maxCount / total) / 10.0);
        if (total > 1 && maxCount * 2 > total) {
            tips.add("同一所院校占 " + maxCount + "/" + total + " 项，建议核对同校项目之间的关联风险");
            if ("均衡".equals(riskLevel)) riskLevel = "院校集中";
        }
        long unchecked = items.stream().filter(item -> !"MATCH".equals(item.getEligibility())).count();
        long historical = items.stream().filter(item -> Boolean.TRUE.equals(item.getReferenceOnly())).count();
        gradient.put("historical", historical);
        if (historical > 0) {
            tips.add(historical + " 项仅有历史记录，涉及这些志愿的概率和分档仅模拟历史门槛，请核实当年是否招生");
        }
        if (unchecked > 0) {
            tips.add("有 " + unchecked + " 项资格或当年计划仍需核验");
            if ("均衡".equals(riskLevel)) riskLevel = "资格待核验";
        }
        gradient.put("riskLevel", riskLevel);
        gradient.put("tips", tips);
        return gradient;
    }

    /**
     * 方案整体风险评估（模块7 界面 / 模块9）。
     *
     * 除冲稳保统计外，额外给出：
     *  - 平均录取概率；
     *  - 已评估志愿占比；
     *  - 志愿顺序是否符合“冲→稳→保”梯度；
     *  - 风险等级与优化建议。
     */
    public Map<String, Object> assessment(Long planId) {
        return buildAssessment(ownPlan(planId));
    }

    private Map<String, Object> buildAssessment(VolunteerPlan plan) {
        return buildAssessment(plan, listItems(plan.getId()));
    }

    private Map<String, Object> buildAssessment(VolunteerPlan plan, List<VolunteerItem> items) {
        Map<String, Object> gradient = gradient(items);
        int evaluated = 0;
        double sum = 0;
        double min = 1;
        double max = 0;
        for (VolunteerItem item : items) {
            if (item.getProbability() == null) {
                continue;
            }
            double p = item.getProbability().doubleValue();
            evaluated++;
            sum += p;
            min = Math.min(min, p);
            max = Math.max(max, p);
        }
        double avg = evaluated == 0 ? 0 : sum / evaluated;
        boolean orderOk = orderFollowsGradient(items);

        Map<String, Object> probabilities = new LinkedHashMap<>();
        probabilities.put("evaluated", evaluated);
        probabilities.put("unevaluated", items.size() - evaluated);
        probabilities.put("average", evaluated == 0 ? null : Math.round(avg * 1000) / 1000.0);
        probabilities.put("min", evaluated == 0 ? null : Math.round(min * 1000) / 1000.0);
        probabilities.put("max", evaluated == 0 ? null : Math.round(max * 1000) / 1000.0);
        probabilities.put("coveragePercent", items.isEmpty() ? 0 : Math.round(1000.0 * evaluated / items.size()) / 10.0);
        probabilities.put("note", "覆盖率表示可评估志愿的比例。各志愿相关，单项估计不能合成为整套方案录取率。");

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("planId", plan.getId());
        result.put("name", plan.getName());
        result.put("province", plan.getProvince());
        result.put("examYear", plan.getExamYear());
        result.put("category", plan.getCategory());
        result.put("score", plan.getScore());
        result.put("rankNo", plan.getRankNo());
        result.put("status", plan.getStatus());
        result.put("itemCount", items.size());
        result.put("modelVersion", plan.getModelVersion());
        result.put("dataVersion", plan.getDataVersion());
        result.put("evaluatedAt", plan.getEvaluatedAt());
        result.put("probabilities", probabilities);
        result.put("gradient", gradient);
        result.put("orderOk", evaluated == 0 ? null : orderOk);
        result.put("riskLevel", gradient.get("riskLevel"));
        result.put("items", items);
        return result;
    }

    /**
     * 多方案横向对比（一次最多 6 套）。
     */
    public Map<String, Object> compare(List<Long> planIds) {
        if (planIds == null || planIds.isEmpty()) {
            throw new BizException("请选择要对比的方案");
        }
        if (planIds.size() > 6) {
            throw new BizException("一次最多对比 6 套方案");
        }
        List<Map<String, Object>> list = new ArrayList<>();
        for (Long planId : planIds) {
            Map<String, Object> assessment = assessment(planId);
            Map<String, Object> summary = new LinkedHashMap<>();
            summary.put("planId", assessment.get("planId"));
            summary.put("name", assessment.get("name"));
            summary.put("status", assessment.get("status"));
            summary.put("province", assessment.get("province"));
            summary.put("examYear", assessment.get("examYear"));
            summary.put("category", assessment.get("category"));
            summary.put("score", assessment.get("score"));
            summary.put("rankNo", assessment.get("rankNo"));
            summary.put("itemCount", assessment.get("itemCount"));
            summary.put("modelVersion", assessment.get("modelVersion"));
            summary.put("dataVersion", assessment.get("dataVersion"));
            summary.put("evaluatedAt", assessment.get("evaluatedAt"));
            summary.put("gradient", assessment.get("gradient"));
            summary.put("probabilities", assessment.get("probabilities"));
            summary.put("orderOk", assessment.get("orderOk"));
            summary.put("riskLevel", assessment.get("riskLevel"));
            list.add(summary);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("plans", list);
        boolean different = list.stream().anyMatch(row -> row.get("modelVersion") == null
                || row.get("dataVersion") == null || "未标记".equals(row.get("dataVersion"))
                || !Objects.equals(row.get("modelVersion"), list.get(0).get("modelVersion"))
                || !Objects.equals(row.get("dataVersion"), list.get(0).get("dataVersion")));
        result.put("versionMismatch", different);
        result.put("note", different ? "方案的模型或数据版本不一致或未知，建议复制后重评再比较"
                : "对比基于各方案最近一次评估结果");
        return result;
    }

    /**
     * 导出方案为 CSV（UTF-8 BOM，Excel 可直接打开；PDF 由独立导出接口生成）。
     */
    public String exportCsv(Long planId) {
        return buildCsv(ownPlan(planId));
    }

    private String buildCsv(VolunteerPlan plan) {
        List<VolunteerItem> items = listItems(plan.getId());
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF');
        sb.append("序号,院校名称,院校代码,专业名称,专业组,批次,选科要求,录取概率,冲稳保,预测门槛位次,备注,招生类型,专业代码,资格核验,评估依据,待评原因,模型版本,数据版本,评估时间\r\n");
        for (VolunteerItem item : items) {
            sb.append(item.getSortOrder() == null ? "" : item.getSortOrder()).append(',');
            sb.append(csv(item.getSchoolName())).append(',');
            sb.append(csv(item.getSchoolCode())).append(',');
            sb.append(csv(item.getMajorName())).append(',');
            sb.append(csv(item.getMajorGroup())).append(',');
            sb.append(csv(item.getBatch())).append(',');
            sb.append(csv(item.getSubjectRequirement())).append(',');
            sb.append(item.getProbability() == null ? ""
                    : item.getProbability().multiply(BigDecimal.valueOf(100)).setScale(1, RoundingMode.HALF_UP) + "%").append(',');
            sb.append(csv(item.getBucket())).append(',');
            sb.append(item.getPredictedRank() == null ? "" : item.getPredictedRank()).append(',');
            sb.append(csv(item.getRemark())).append(',');
            sb.append(csv(item.getEnrollType())).append(',').append(csv(item.getMajorCode())).append(',');
            sb.append(csv(item.getEligibilityNote())).append(',').append(csv(item.getHistoryScope())).append(',');
            sb.append(csv(item.getEvaluationReason())).append(',').append(csv(plan.getModelVersion())).append(',');
            sb.append(csv(plan.getDataVersion())).append(',').append(plan.getEvaluatedAt() == null ? "" : plan.getEvaluatedAt())
                    .append("\r\n");
        }
        return sb.toString();
    }

    /* ===================== 家长只读查看考生方案（模块9） ===================== */

    /**
     * 家长已绑定的考生列表。
     */
    public List<Map<String, Object>> children() {
        Long userId = currentUserId();
        if (!Constants.ROLE_PARENT.equals(UserContext.getRole())) {
            throw new BizException("仅家长账号可查看绑定的考生");
        }
        return parentBindingMapper.selectChildren(userId);
    }

    /**
     * 家长只读查看某个已绑定考生的方案列表。
     */
    public List<Map<String, Object>> studentPlans(Long studentUserId) {
        requireBoundStudent(studentUserId);
        List<VolunteerPlan> plans = planMapper.selectList(new LambdaQueryWrapper<VolunteerPlan>()
                .eq(VolunteerPlan::getUserId, studentUserId)
                .orderByDesc(VolunteerPlan::getUpdatedAt));
        List<Map<String, Object>> result = new ArrayList<>();
        if (plans.isEmpty()) {
            return result;
        }
        List<Long> planIds = plans.stream().map(VolunteerPlan::getId).collect(Collectors.toList());
        List<VolunteerItem> allItems = itemMapper.selectList(new LambdaQueryWrapper<VolunteerItem>()
                .in(VolunteerItem::getPlanId, planIds));
        Map<Long, List<VolunteerItem>> grouped = allItems.stream()
                .collect(Collectors.groupingBy(VolunteerItem::getPlanId));
        for (VolunteerPlan plan : plans) {
            result.add(planSummary(plan, grouped.getOrDefault(plan.getId(), new ArrayList<>())));
        }
        return result;
    }

    /**
     * 家长只读查看考生方案详情。
     */
    public Map<String, Object> studentPlanDetail(Long studentUserId, Long planId) {
        return buildDetail(requireBoundStudentPlan(studentUserId, planId));
    }

    /**
     * 家长只读查看考生方案评估。
     */
    public Map<String, Object> studentPlanAssessment(Long studentUserId, Long planId) {
        Map<String, Object> assessment = buildAssessment(requireBoundStudentPlan(studentUserId, planId));
        assessment.put("readOnly", true);
        return assessment;
    }

    /**
     * 家长导出考生方案 CSV（只读）。
     */
    public String studentPlanExportCsv(Long studentUserId, Long planId) {
        return buildCsv(requireBoundStudentPlan(studentUserId, planId));
    }

    private VolunteerPlan requireBoundStudentPlan(Long studentUserId, Long planId) {
        requireBoundStudent(studentUserId);
        VolunteerPlan plan = planMapper.selectById(planId);
        if (plan == null) {
            throw new BizException("方案不存在");
        }
        if (!studentUserId.equals(plan.getUserId())) {
            throw new BizException("该方案不属于已绑定的考生");
        }
        return plan;
    }

    private void requireBoundStudent(Long studentUserId) {
        if (studentUserId == null) {
            throw new BizException("请选择考生");
        }
        if (!Constants.ROLE_PARENT.equals(UserContext.getRole())) {
            throw new BizException("仅家长账号可查看绑定考生的方案");
        }
        int count = parentBindingMapper.countBinding(currentUserId(), studentUserId);
        if (count == 0) {
            throw new BizException("无权查看该考生方案（未绑定或已解绑）");
        }
    }

    private Map<String, Object> planSummary(VolunteerPlan plan, List<VolunteerItem> items) {
        Map<String, Object> map = planBasicMap(plan);
        Map<String, Object> gradient = gradient(items);
        map.put("itemCount", items.size());
        map.put("chongCount", gradient.get("chong"));
        map.put("wenCount", gradient.get("wen"));
        map.put("baoCount", gradient.get("bao"));
        map.put("riskLevel", gradient.get("riskLevel"));
        map.put("readOnly", true);
        return map;
    }

    private boolean orderFollowsGradient(List<VolunteerItem> items) {
        int last = -1;
        for (VolunteerItem item : items) {
            int rank = bucketOrder(item.getBucket());
            if (rank < 0) {
                continue;
            }
            if (rank < last) {
                return false;
            }
            last = rank;
        }
        return true;
    }

    private int bucketOrder(String bucket) {
        if ("冲".equals(bucket)) {
            return 0;
        }
        if ("稳".equals(bucket)) {
            return 1;
        }
        if ("保".equals(bucket)) {
            return 2;
        }
        return -1;
    }

    private String csv(String value) {
        if (value == null) {
            return "";
        }
        String v = value.replace("\r", " ").replace("\n", " ").replace("\"", "\"\"");
        if (v.stripLeading().matches("^[=+@-].*")) v = "'" + v;
        if (v.contains(",") || v.contains("\"")) {
            return "\"" + v + "\"";
        }
        return v;
    }

    private List<VolunteerItem> listItems(Long planId) {
        return itemMapper.selectList(new LambdaQueryWrapper<VolunteerItem>()
                .eq(VolunteerItem::getPlanId, planId)
                .orderByAsc(VolunteerItem::getSortOrder)
                .orderByAsc(VolunteerItem::getId));
    }

    private int nextSortOrder(Long planId) {
        List<VolunteerItem> items = listItems(planId);
        int max = 0;
        for (VolunteerItem item : items) {
            if (item.getSortOrder() != null && item.getSortOrder() > max) {
                max = item.getSortOrder();
            }
        }
        return max + 1;
    }

    private void normalizeSort(Long planId) {
        List<VolunteerItem> items = listItems(planId);
        int order = 1;
        for (VolunteerItem item : items) {
            if (item.getSortOrder() == null || item.getSortOrder() != order) {
                item.setSortOrder(order);
                itemMapper.updateById(item);
            }
            order++;
        }
    }

    private VolunteerPlan ownPlan(Long planId) {
        return requireOwner(planMapper.selectById(planId));
    }

    /** 所有修改在事务内先锁定同一条方案，避免校验草稿后并发提交或重复插入志愿。 */
    private VolunteerPlan lockPlan(Long planId) {
        return requireOwner(planMapper.selectOne(new LambdaQueryWrapper<VolunteerPlan>()
                .eq(VolunteerPlan::getId, planId).last("FOR UPDATE")));
    }

    private VolunteerPlan requireOwner(VolunteerPlan plan) {
        if (plan == null) {
            throw new BizException("方案不存在");
        }
        if (!currentUserId().equals(plan.getUserId())) {
            throw new BizException("无权访问该方案");
        }
        return plan;
    }

    private void ensureEditable(VolunteerPlan plan) {
        if (STATUS_CONFIRMED.equals(plan.getStatus())) {
            throw new BizException("模拟方案已确认，如需修改请先复制");
        }
    }

    private Long currentUserId() {
        Long userId = UserContext.getUserId();
        if (userId == null) {
            throw new BizException("请先登录");
        }
        return userId;
    }

    private Map<String, Object> planBasicMap(VolunteerPlan plan) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("id", plan.getId());
        map.put("name", plan.getName());
        map.put("province", plan.getProvince());
        map.put("examYear", plan.getExamYear());
        map.put("category", plan.getCategory());
        map.put("score", plan.getScore());
        map.put("rankNo", plan.getRankNo());
        map.put("status", plan.getStatus());
        map.put("remark", plan.getRemark());
        map.put("studentUserId", plan.getStudentUserId());
        map.put("subjectChoice", plan.getSubjectChoice());
        map.put("modelVersion", plan.getModelVersion());
        map.put("dataVersion", plan.getDataVersion());
        map.put("evaluatedAt", plan.getEvaluatedAt());
        if (Objects.equals(UserContext.getUserId(), plan.getUserId())) {
            map.put("shareCode", plan.getShareCode());
            map.put("shareCreatedAt", plan.getShareCreatedAt());
        }
        map.put("createdAt", plan.getCreatedAt());
        map.put("updatedAt", plan.getUpdatedAt());
        return map;
    }

    private String trim(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }
}
