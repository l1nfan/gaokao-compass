package com.linfan.gaokao.recommend.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.common.ScoreLimits;
import com.linfan.gaokao.common.UserContext;
import com.linfan.gaokao.recommend.dto.AiIntentRequest;
import com.linfan.gaokao.recommend.dto.RecommendRequest;
import com.linfan.gaokao.recommend.service.RecommendationService;
import com.linfan.gaokao.recommend.service.VolunteerPlanService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * AI 志愿助手：只负责“解析条件/解释结果/体检建议”，不计算位次和概率。
 * 所有事实数据来自 RecommendationService / VolunteerPlanService 的确定性结果。
 */
@Service
public class AiService {

    private static final Logger log = LoggerFactory.getLogger(AiService.class);
    private static final String DISCLAIMER = "AI 解读基于当前系统数据和概率模型生成，仅供参考，不保证录取；请以省考试院和高校官方公布为准。";

    private static final Set<String> PROVINCES = Set.of(
            "北京", "天津", "河北", "山西", "内蒙古", "辽宁", "吉林", "黑龙江", "上海", "江苏",
            "浙江", "安徽", "福建", "江西", "山东", "河南", "湖北", "湖南", "广东", "广西",
            "海南", "重庆", "四川", "贵州", "云南", "西藏", "陕西", "甘肃", "青海", "宁夏", "新疆"
    );

    private static final String INTENT_SYSTEM = """
            你是高考志愿辅助系统的条件解析器。只做一件事：把用户自然语言转换成系统筛选条件。
            你必须只输出一个 JSON 对象，不要输出 Markdown、解释或多余文字。
            字段：province, category, examYear, score, rank, majorKeyword, schoolKeyword,
            schoolProvince, batch, subjectChoice, is985, is211, excludeSpecial,
            limitPerLayer, recognized, unsupported, reply。
            规则：
            1. 未提及的字段输出 null，特别是 score 和 rank，不要照抄表单中的旧分数或位次。
            2. 不要编造分数、位次；用户说“位次3万”时 rank=30000。
            3. 用户说“省内/本省”时，schoolProvince 等于 province。
            4. 专业只输出一个最具代表性的关键词；多个专业写入 unsupported 说明“暂只支持一个专业倾向”。
            5. 批次只输出“本科批”或“专科批”或 null；科类只输出“物理类/历史类/理科/文科/综合”或 null。
            6. 用户提到城市、学费、就业等系统无法筛选的条件，写入 unsupported。
            7. recognized 是给用户看的已识别条件数组，每条不超过 30 字；reply 是一句简短确认。
            8. subjectChoice 只填写用户明确说明的本人选科，用 + 连接，如物理+化学+地理。不要从意向专业推断。
            """;

    private static final String EXPLAIN_SYSTEM = """
            你是高考志愿辅助系统的结果解读助手。你只能依据用户消息中给出的 JSON 数据解释，
            不得编造院校、专业、分数、位次、概率、年份或政策。
            你必须只输出一个 JSON 对象，不要输出 Markdown。
            JSON 字段：summary（一段总结）, positioning（考生定位说明）, layerInsights（数组，每项 {label, insight}）,
            suggestions（数组，每项 {title, detail}）, dataNotes（字符串数组）, disclaimer。
            仅有历史参考、资格待核验或待评估的项目不得描述为当年已确认可报。
            summary 必须说明冲稳保数量和主要限制；layerInsights 按冲/稳/保解释；
            suggestions 给 2~4 条可执行调整建议；dataNotes 只能引用 JSON 中出现的 baseYear；
            disclaimer 必须包含“不保证录取、仅供参考”。
            面向考生和家长输出自然语言，禁止提及 JSON、字段名（如 preferencesApplied）、prompt、
            系统内部结构或内部记录数；不要描述你是如何推理的。
            """;

    private static final String AUDIT_SYSTEM = """
            你是高考志愿方案体检助手。你只能依据用户消息中给出的方案结构化 JSON 判断，
            不得编造未提供的志愿、概率、选科要求或检查结果。
            你必须只输出一个 JSON 对象，不要输出 Markdown。
            JSON 字段：summary（一段总体判断）, findings（数组，每项 {level, title, evidence, advice}）,
            nextSteps（字符串数组）, disclaimer。
            level 只能是“高/中/低”；findings 优先指出保底不足、梯度异常、无效/未评估志愿、选科风险；
            覆盖率只表示已评估志愿的占比，不得估算整套方案录取概率。
            evidence 必须引用 JSON 中的数字或字段；nextSteps 给用户可执行动作；
            disclaimer 必须包含“AI 体检仅供参考，不保证录取”。
            面向考生和家长输出自然语言，禁止提及 JSON、字段名、prompt、系统内部结构或内部记录数。
            """;

    private final ObjectMapper objectMapper;
    private final DeepSeekClient deepSeekClient;
    private final RecommendationService recommendationService;
    private final VolunteerPlanService volunteerPlanService;

    public AiService(ObjectMapper objectMapper, DeepSeekClient deepSeekClient,
                     RecommendationService recommendationService, VolunteerPlanService volunteerPlanService) {
        this.objectMapper = objectMapper;
        this.deepSeekClient = deepSeekClient;
        this.recommendationService = recommendationService;
        this.volunteerPlanService = volunteerPlanService;
    }

    public Map<String, Object> status() {
        Map<String, Object> status = new LinkedHashMap<>();
        status.put("enabled", deepSeekClient.isConfigured());
        status.put("provider", "DeepSeek");
        status.put("model", deepSeekClient.model());
        status.put("privacy", "AI 功能会发送需求描述、筛选条件或志愿摘要。系统会尝试遮蔽个人信息，请勿输入姓名、联系方式和证件号码。");
        return status;
    }

    public Map<String, Object> parseIntent(AiIntentRequest request) {
        if (request == null || !StringUtils.hasText(request.getText())) {
            throw new BizException("请先输入一句志愿需求");
        }
        String text = request.getText().trim();
        if (text.length() > 500) {
            throw new BizException("描述太长了，请控制在 500 字以内");
        }
        RecommendRequest current = request.getCurrent() == null ? new RecommendRequest() : request.getCurrent();
        try {
            Map<String, Object> currentMap = currentForm(current);
            String userPrompt = "当前表单：\n" + AiPrivacy.json(objectMapper, currentMap)
                    + "\n用户输入：\n" + AiPrivacy.redact(text);
            JsonNode json = readJsonObject(deepSeekClient.completeJson(INTENT_SYSTEM, userPrompt));

            String province = normalizeProvince(firstText(json, "province"), current.getProvince());
            String category = normalizeCategory(firstText(json, "category"), current.getCategory());
            Integer examYear = normalizeYear(intValue(json, "examYear"), current.getExamYear());
            Integer score = intValue(json, "score");
            Integer rank = intValue(json, "rank");
            boolean scopeChanged = !Objects.equals(province, current.getProvince())
                    || !Objects.equals(category, current.getCategory())
                    || !Objects.equals(examYear, current.getExamYear());
            boolean newScore = score != null && !score.equals(current.getScore());
            boolean newRank = rank != null && !rank.equals(current.getRank());
            // 模型可能重复表单里的旧值。变更成绩后只保留本次指定的新依据，由服务端换算另一项。
            if (!newRank) {
                rank = scopeChanged || newScore ? null : current.getRank();
            }
            if (!newScore) {
                score = newRank ? null : current.getScore();
            }
            ScoreLimits.validate(province, score);
            if (rank != null && rank <= 0) {
                throw new BizException("位次应大于等于 1");
            }
            String majorKeyword = firstText(json, "majorKeyword");
            if (!StringUtils.hasText(majorKeyword)) {
                majorKeyword = current.getMajorKeyword();
            }
            String schoolKeyword = firstText(json, "schoolKeyword");
            if (!StringUtils.hasText(schoolKeyword)) {
                schoolKeyword = current.getSchoolKeyword();
            }
            String schoolProvinceRaw = firstText(json, "schoolProvince");
            String schoolProvince;
            if ("省内".equals(schoolProvinceRaw) || "本省".equals(schoolProvinceRaw)) {
                schoolProvince = province;
            } else {
                schoolProvince = normalizeProvince(schoolProvinceRaw, current.getSchoolProvince());
            }
            String batch = normalizeBatch(firstText(json, "batch"), current.getBatch());
            String subjects = firstText(json, "subjectChoice");
            if (subjects != null && !subjects.matches("(物理|历史|化学|生物|政治|地理|技术)([+](物理|历史|化学|生物|政治|地理|技术)){0,2}")) {
                subjects = null;
            }
            Integer is985 = normalizeBinary(intValue(json, "is985"), current.getIs985());
            Integer is211 = normalizeBinary(intValue(json, "is211"), current.getIs211());
            Boolean excludeSpecial = boolValue(json, "excludeSpecial");
            if (excludeSpecial == null) {
                excludeSpecial = current.getExcludeSpecial() == null ? Boolean.TRUE : current.getExcludeSpecial();
            }
            int limitPerLayer = clamp(intValue(json, "limitPerLayer") == null
                    ? 6 : intValue(json, "limitPerLayer"), 3, 30);

            Map<String, Object> conditions = new LinkedHashMap<>();
            conditions.put("province", province);
            conditions.put("category", category);
            conditions.put("examYear", examYear);
            conditions.put("score", score);
            conditions.put("rank", rank);
            conditions.put("majorKeyword", majorKeyword == null ? "" : majorKeyword);
            conditions.put("schoolKeyword", schoolKeyword == null ? "" : schoolKeyword);
            conditions.put("schoolProvince", schoolProvince == null ? "" : schoolProvince);
            conditions.put("batch", batch == null ? "" : batch);
            if (subjects != null) conditions.put("subjectChoice", subjects);
            conditions.put("is985", is985);
            conditions.put("is211", is211);
            conditions.put("excludeSpecial", excludeSpecial);
            conditions.put("limitPerLayer", limitPerLayer);

            List<String> recognized = stringList(json, "recognized");
            if (recognized.isEmpty()) {
                recognized = buildRecognized(conditions);
            }
            List<String> unsupported = stringList(json, "unsupported");
            String reply = textValue(json, "reply");
            if (!StringUtils.hasText(reply)) {
                reply = "已识别你的条件，请确认后生成推荐。";
            }

            Map<String, Object> result = new LinkedHashMap<>();
            result.put("conditions", conditions);
            result.put("recognized", recognized);
            result.put("unsupported", unsupported);
            result.put("reply", reply);
            result.put("model", deepSeekClient.model());
            return result;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException("AI 无法解析这段描述，请换一种说法或手动填写条件");
        }
    }

    public Map<String, Object> explain(RecommendRequest request) {
        if (request == null) {
            throw new BizException("缺少推荐条件");
        }
        Map<String, Object> recommendation = recommendationService.recommend(request);
        Map<String, Object> context = compactRecommendation(recommendation);
        try {
            String userPrompt = "推荐结果 JSON：\n" + AiPrivacy.json(objectMapper, context);
            JsonNode json = readJsonObject(deepSeekClient.completeJson(EXPLAIN_SYSTEM, userPrompt));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("summary", fallbackText(textValue(json, "summary"),
                    "本次推荐结果已按概率模型生成，请结合冲稳保分布和参考年份理解。"));
            result.put("positioning", textValue(json, "positioning"));
            result.put("layerInsights", objectList(json, "layerInsights", "label", "insight"));
            result.put("suggestions", objectList(json, "suggestions", "title", "detail"));
            result.put("dataNotes", stringList(json, "dataNotes"));
            String disclaimer = textValue(json, "disclaimer");
            result.put("disclaimer", StringUtils.hasText(disclaimer) ? disclaimer : DISCLAIMER);
            result.put("model", deepSeekClient.model());
            return result;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            log.warn("AI 推荐解读失败: {}", e.getMessage(), e);
            throw new BizException("AI 解读失败，请稍后重试");
        }
    }

    public Map<String, Object> audit(Long planId) {
        if (UserContext.getUserId() == null) {
            throw new BizException(401, "登录后才能使用 AI 方案体检");
        }
        Map<String, Object> assessment = volunteerPlanService.assessment(planId);
        Map<String, Object> context = compactAssessment(assessment);
        try {
            String userPrompt = "方案体检 JSON：\n" + AiPrivacy.json(objectMapper, context);
            JsonNode json = readJsonObject(deepSeekClient.completeJson(AUDIT_SYSTEM, userPrompt));
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("summary", fallbackText(textValue(json, "summary"), "当前方案已生成结构化体检结果。"));
            result.put("findings", normalizeFindings(json));
            result.put("nextSteps", stringList(json, "nextSteps"));
            String disclaimer = textValue(json, "disclaimer");
            result.put("disclaimer", StringUtils.hasText(disclaimer) ? disclaimer : DISCLAIMER);
            result.put("model", deepSeekClient.model());
            return result;
        } catch (BizException e) {
            throw e;
        } catch (Exception e) {
            throw new BizException("AI 方案体检失败，请稍后重试");
        }
    }

    private Map<String, Object> currentForm(RecommendRequest current) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("province", current.getProvince());
        map.put("category", current.getCategory());
        map.put("examYear", current.getExamYear());
        map.put("score", current.getScore());
        map.put("rank", current.getRank());
        map.put("majorKeyword", current.getMajorKeyword());
        map.put("schoolKeyword", current.getSchoolKeyword());
        map.put("schoolProvince", current.getSchoolProvince());
        map.put("batch", current.getBatch());
        map.put("subjectChoice", current.getSubjectChoice());
        map.put("is985", current.getIs985());
        map.put("is211", current.getIs211());
        map.put("excludeSpecial", current.getExcludeSpecial());
        map.put("limitPerLayer", current.getLimitPerLayer());
        return map;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> compactRecommendation(Map<String, Object> recommendation) {
        Map<String, Object> context = new LinkedHashMap<>();
        if (recommendation.get("candidate") instanceof Map<?, ?> candidate) {
            Map<String, Object> summary = new LinkedHashMap<>();
            for (String key : List.of("province", "category", "examYear", "score", "rank")) {
                summary.put(key, candidate.get(key));
            }
            context.put("candidate", summary);
        }
        context.put("filters", recommendation.get("filters"));
        context.put("candidatePool", recommendation.get("candidatePool"));
        context.put("referenceOnly", recommendation.get("referenceOnly"));
        context.put("planCoverage", recommendation.get("planCoverage"));
        context.put("pendingCount", recommendation.get("pendingCount"));
        context.put("matchedCount", recommendation.get("matchedCount"));
        context.put("limitPerLayer", recommendation.get("limitPerLayer"));
        context.put("historyMappingNote", recommendation.get("historyMappingNote"));
        context.put("preferencesApplied", recommendation.get("preferencesApplied"));

        Map<String, Object> layers = new LinkedHashMap<>();
        LinkedHashSet<Integer> years = new LinkedHashSet<>();
        Object rawLayers = recommendation.get("layers");
        if (rawLayers instanceof Map<?, ?> rawMap) {
            for (String layer : List.of("chong", "wen", "bao", "pending")) {
                Object layerObject = rawMap.get(layer);
                if (!(layerObject instanceof Map<?, ?> layerMap)) {
                    continue;
                }
                Map<String, Object> compactLayer = new LinkedHashMap<>();
                compactLayer.put("count", layerMap.get("count"));
                List<Map<String, Object>> compactItems = new ArrayList<>();
                Object itemsObject = layerMap.get("items");
                if (itemsObject instanceof List<?> items) {
                    for (Object itemObject : items.stream().limit(3).toList()) {
                        if (itemObject instanceof Map<?, ?> item) {
                            Map<String, Object> compact = new LinkedHashMap<>();
                            compact.put("majorGroup", item.get("majorGroup"));
                            compact.put("enrollType", item.get("enrollType"));
                            compact.put("eligibility", item.get("eligibility"));
                            compact.put("reason", item.get("reason"));
                            compact.put("historyScope", item.get("historyScope"));
                            compact.put("schoolName", item.get("schoolName"));
                            compact.put("majorName", item.get("majorName"));
                            compact.put("batch", item.get("batch"));
                            compact.put("probabilityPercent", item.get("probabilityPercent"));
                            compact.put("baseYear", item.get("baseYear"));
                            compact.put("baseMinScore", item.get("baseMinScore"));
                            compact.put("baseMinRank", item.get("baseMinRank"));
                            compact.put("predictedRank", item.get("predictedRank"));
                            compact.put("subjectRequirement", item.get("subjectRequirement"));
                            compactItems.add(compact);
                            Object year = item.get("baseYear");
                            if (year instanceof Number number) {
                                years.add(number.intValue());
                            }
                        }
                    }
                }
                compactLayer.put("items", compactItems);
                layers.put(layer, compactLayer);
            }
        }
        context.put("layers", layers);
        context.put("dataYears", new ArrayList<>(years));
        return context;
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> compactAssessment(Map<String, Object> assessment) {
        Map<String, Object> context = new LinkedHashMap<>();
        context.put("province", assessment.get("province"));
        context.put("examYear", assessment.get("examYear"));
        context.put("category", assessment.get("category"));
        context.put("score", assessment.get("score"));
        context.put("rankNo", assessment.get("rankNo"));
        context.put("itemCount", assessment.get("itemCount"));
        context.put("riskLevel", assessment.get("riskLevel"));
        context.put("orderOk", assessment.get("orderOk"));
        context.put("gradient", assessment.get("gradient"));
        context.put("probabilities", assessment.get("probabilities"));

        List<Map<String, Object>> items = new ArrayList<>();
        Object rawItems = assessment.get("items");
        if (rawItems instanceof List<?> list) {
            for (Object itemObject : list.stream().limit(40).toList()) {
                Map<?, ?> item;
                if (itemObject instanceof Map<?, ?> map) {
                    item = map;
                } else {
                    item = objectMapper.convertValue(itemObject, Map.class);
                }
                Map<String, Object> compact = new LinkedHashMap<>();
                compact.put("sortOrder", item.get("sortOrder"));
                compact.put("majorGroup", item.get("majorGroup"));
                compact.put("eligibility", item.get("eligibility"));
                compact.put("referenceOnly", item.get("referenceOnly"));
                compact.put("schoolName", item.get("schoolName"));
                compact.put("majorName", item.get("majorName"));
                compact.put("batch", item.get("batch"));
                compact.put("probability", item.get("probability"));
                compact.put("bucket", item.get("bucket"));
                compact.put("predictedRank", item.get("predictedRank"));
                compact.put("subjectRequirement", item.get("subjectRequirement"));
                items.add(compact);
            }
        }
        context.put("items", items);
        return context;
    }

    private List<String> buildRecognized(Map<String, Object> conditions) {
        List<String> list = new ArrayList<>();
        if (conditions.get("province") != null) {
            list.add(String.valueOf(conditions.get("province")));
        }
        if (conditions.get("category") != null) {
            list.add(String.valueOf(conditions.get("category")));
        }
        if (conditions.get("score") != null) {
            list.add(conditions.get("score") + " 分");
        }
        if (conditions.get("rank") != null) {
            list.add("位次 " + conditions.get("rank"));
        }
        if (conditions.get("subjectChoice") != null) {
            list.add("选科 " + conditions.get("subjectChoice"));
        }
        if (StringUtils.hasText(String.valueOf(conditions.get("majorKeyword")))) {
            list.add("专业：" + conditions.get("majorKeyword"));
        }
        if (StringUtils.hasText(String.valueOf(conditions.get("schoolProvince")))) {
            list.add("院校地域：" + conditions.get("schoolProvince"));
        }
        if (StringUtils.hasText(String.valueOf(conditions.get("batch")))) {
            list.add(String.valueOf(conditions.get("batch")));
        }
        if (Boolean.TRUE.equals(conditions.get("excludeSpecial"))) {
            list.add("排除中外合作/高收费");
        }
        return list;
    }

    private List<Map<String, Object>> normalizeFindings(JsonNode json) {
        List<Map<String, Object>> findings = new ArrayList<>();
        JsonNode array = json.path("findings");
        if (!array.isArray()) {
            return findings;
        }
        for (JsonNode node : array) {
            Map<String, Object> finding = new LinkedHashMap<>();
            String level = textValue(node, "level");
            finding.put("level", ("高".equals(level) || "中".equals(level) || "低".equals(level)) ? level : "中");
            finding.put("title", fallbackText(textValue(node, "title"), "需要关注"));
            finding.put("evidence", textValue(node, "evidence"));
            finding.put("advice", textValue(node, "advice"));
            findings.add(finding);
        }
        return findings;
    }

    private List<Map<String, Object>> objectList(JsonNode json, String field, String... keys) {
        List<Map<String, Object>> result = new ArrayList<>();
        JsonNode array = json.path(field);
        if (!array.isArray()) {
            return result;
        }
        for (JsonNode node : array) {
            Map<String, Object> item = new LinkedHashMap<>();
            for (String key : keys) {
                item.put(key, textValue(node, key));
            }
            result.add(item);
        }
        return result;
    }

    private List<String> stringList(JsonNode json, String field) {
        List<String> result = new ArrayList<>();
        JsonNode node = json.path(field);
        if (node.isArray()) {
            for (JsonNode item : node) {
                String value = item.isTextual() ? item.asText().trim() : "";
                if (StringUtils.hasText(value) && result.size() < 8) {
                    result.add(value.length() > 200 ? value.substring(0, 200) : value);
                }
            }
        } else if (node.isTextual() && StringUtils.hasText(node.asText())) {
            result.add(node.asText().trim());
        }
        return result;
    }

    private JsonNode readJsonObject(String content) throws Exception {
        String value = content == null ? "" : content.trim();
        if (value.startsWith("```")) {
            value = value.replaceFirst("^```(?:json)?\\s*", "");
            value = value.replaceFirst("\\s*```$", "");
        }
        int start = value.indexOf('{');
        int end = value.lastIndexOf('}');
        if (start >= 0 && end > start) {
            value = value.substring(start, end + 1);
        }
        JsonNode json = null;
        try {
            json = objectMapper.readTree(value);
        } catch (Exception e) {
            log.warn("AI JSON 解析失败 len={}, err={}", value.length(), e.getMessage());
            throw e;
        }
        if (json == null || !json.isObject()) {
            throw new BizException("AI 返回格式异常，请重试");
        }
        return json;
    }

    private String firstText(JsonNode json, String field) {
        return textValue(json, field);
    }

    private String textValue(JsonNode json, String field) {
        if (json == null) {
            return null;
        }
        JsonNode node = json.path(field);
        if (node.isTextual()) {
            String value = node.asText().trim();
            return StringUtils.hasText(value) ? value : null;
        }
        if (node.isArray()) {
            for (JsonNode item : node) {
                if (item.isTextual() && StringUtils.hasText(item.asText())) {
                    return item.asText().trim();
                }
            }
        }
        return null;
    }

    private Integer intValue(JsonNode json, String field) {
        if (json == null) {
            return null;
        }
        JsonNode node = json.path(field);
        if (node.isInt() || node.isLong()) {
            return node.asInt();
        }
        if (node.isTextual()) {
            String digits = node.asText().replaceAll("[^0-9]", "");
            if (StringUtils.hasText(digits)) {
                try {
                    return Integer.parseInt(digits);
                } catch (NumberFormatException ignored) {
                    return null;
                }
            }
        }
        return null;
    }

    private Boolean boolValue(JsonNode json, String field) {
        if (json == null) {
            return null;
        }
        JsonNode node = json.path(field);
        if (node.isBoolean()) {
            return node.asBoolean();
        }
        if (node.isTextual()) {
            String value = node.asText().trim();
            if ("true".equalsIgnoreCase(value) || "是".equals(value)) {
                return true;
            }
            if ("false".equalsIgnoreCase(value) || "否".equals(value)) {
                return false;
            }
        }
        return null;
    }

    private String normalizeProvince(String value, String current) {
        String normalized = normalizeProvince(value);
        return normalized == null ? normalizeProvince(current) : normalized;
    }

    private String normalizeProvince(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        String text = value.trim().replace("省", "").replace("市", "")
                .replace("壮族自治区", "").replace("回族自治区", "")
                .replace("维吾尔自治区", "").replace("自治区", "")
                .replace("特别行政区", "");
        for (String province : PROVINCES) {
            if (province.equals(text) || text.startsWith(province)) {
                return province;
            }
        }
        return null;
    }

    private String normalizeCategory(String value, String current) {
        String text = StringUtils.hasText(value) ? value.trim() : "";
        if (text.contains("物理")) {
            return "物理类";
        }
        if (text.contains("历史")) {
            return "历史类";
        }
        if (text.contains("理科")) {
            return "理科";
        }
        if (text.contains("文科")) {
            return "文科";
        }
        if (text.contains("综合")) {
            return "综合";
        }
        return StringUtils.hasText(current) ? current : null;
    }

    private String normalizeBatch(String value, String current) {
        String text = StringUtils.hasText(value) ? value.trim() : "";
        if (text.contains("本科")) {
            return "本科批";
        }
        if (text.contains("专科")) {
            return "专科批";
        }
        if ("不限".equals(text)) {
            return "";
        }
        return current == null ? "" : current;
    }

    private Integer normalizeYear(Integer value, Integer current) {
        int year = value == null ? (current == null ? 2025 : current) : value;
        return Math.max(2022, Math.min(2026, year));
    }

    private Integer normalizeBinary(Integer value, Integer current) {
        if (value == null) {
            return current;
        }
        return value == 1 ? 1 : null;
    }

    private int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private String fallbackText(String value, String fallback) {
        return StringUtils.hasText(value) ? value : fallback;
    }
}
