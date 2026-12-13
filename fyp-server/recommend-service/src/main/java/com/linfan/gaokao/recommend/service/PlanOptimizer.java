package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.recommend.dto.PlanOptimization.Proposal;
import com.linfan.gaokao.recommend.entity.VolunteerItem;
import com.linfan.gaokao.recommend.entity.VolunteerPlan;
import com.linfan.gaokao.recommend.service.AdmissionCatalog.Target;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

/** 仅操作本次评估的副本。同档保留用户顺序，待核验项留在原位，新增项不重复使用院校。 */
final class PlanOptimizer {
    private static final List<String> ORDER = List.of("冲", "稳", "保");
    private static final int MAX_ADDITIONS = 3;
    private final List<VolunteerItem> items;
    private final List<String> notes;
    private final Map<String, Integer> schools = new HashMap<>();
    private final Set<String> majors = new HashSet<>();
    private final Set<String> batches = new HashSet<>();
    private final Map<String, Integer> counts = new HashMap<>();

    PlanOptimizer(List<VolunteerItem> items, List<String> notes) {
        this.items = items;
        this.notes = notes;
        for (var item : items) {
            schools.merge(item.getSchoolName().trim(), 1, Integer::sum);
            if (item.getMajorName() != null) majors.add(item.getMajorName().trim());
            batches.add(Objects.toString(item.getBatch(), "").trim());
            if (verified(item)) counts.merge(item.getBucket(), 1, Integer::sum);
        }
    }

    private static boolean verified(VolunteerItem item) {
        return "MATCH".equals(item.getEligibility()) && Boolean.FALSE.equals(item.getReferenceOnly())
                && item.getBucket() != null && ORDER.contains(item.getBucket());
    }

    List<Proposal> propose(VolunteerPlan plan, Map<String, Object> profile, AdmissionCatalog catalog,
                           ModelConfigService.Settings settings, Consumer<VolunteerItem> evaluate) {
        if (batches.size() != 1 || batches.contains("")) {
            notes.add("请先补全批次，并将不同批次的志愿分开建方案。");
            return List.of();
        }
        int pending = items.size() - counts.values().stream().mapToInt(Integer::intValue).sum();
        if (pending > 0) notes.add(pending + " 项选科冲突、资格待核验或缺少评估依据，留在原位，未计入有效梯度。");
        var ordered = new ArrayList<Proposal>();
        for (var item : items) {
            if (verified(item)) ordered.add(new Proposal(item.getSortOrder(), item, null, null, null, null));
        }
        if (!needs(items.size()).isEmpty()) {
            addAlternatives(plan, profile, catalog, settings, evaluate, ordered);
        }
        ordered.sort(Comparator.comparingInt(p -> ORDER.indexOf(p.item().getBucket())));
        var it = ordered.iterator();
        List<Proposal> result = new ArrayList<>();
        for (var item : items) {
            result.add(verified(item) ? it.next()
                    : new Proposal(item.getSortOrder(), item, "原位保留，请核验", null, null, null));
        }
        it.forEachRemaining(result::add);
        for (int i = 0; i < result.size(); i++) {
            var proposal = result.get(i);
            proposal.item().setSortOrder(i + 1);
            if (proposal.previousOrder() != null) {
                String reason = proposal.reason() != null ? proposal.reason()
                        : proposal.previousOrder() == i + 1 ? "保留" : "按冲、稳、保调整顺序";
                result.set(i, new Proposal(proposal.previousOrder(), proposal.item(), reason, null, null, null));
            }
        }
        return result;
    }

    private record Need(String bucket, String reason) {}

    private List<Need> needs(int size) {
        int safe = counts.getOrDefault("保", 0);
        int stable = counts.getOrDefault("稳", 0);
        int ambitious = counts.getOrDefault("冲", 0);
        var needs = new ArrayList<Need>();
        if (safe < Math.max(1, size / 5)) needs.add(new Need("保", "补充保底志愿"));
        if (stable == 0) needs.add(new Need("稳", "补齐稳档"));
        String reason = ambitious > stable + safe ? "降低冲档占比"
                : schools.values().stream().anyMatch(n -> n * 2 > size) && size > 1 ? "分散同校风险" : null;
        if (reason != null) {
            needs.add(new Need(stable < safe ? "稳" : "保", reason));
            needs.add(new Need(stable < safe ? "保" : "稳", reason));
        }
        return needs;
    }

    private record Candidate(Target target, CutoffModel.Prediction prediction, boolean sameMajor) {}

    private void addAlternatives(VolunteerPlan plan, Map<String, Object> profile, AdmissionCatalog catalog,
                                 ModelConfigService.Settings settings, Consumer<VolunteerItem> evaluate,
                                 List<Proposal> ordered) {
        String batch = batches.iterator().next();
        String preferredBatch = AdmissionCatalog.value(profile, "targetBatch");
        if (!preferredBatch.isBlank() && !preferredBatch.equals(batch)) {
            notes.add("档案目标批次与方案不一致，仅检查原有志愿的排序。");
            return;
        }
        var provinces = preferences(profile, "preferredProvinces");
        var cities = preferences(profile, "preferredCities");
        var wanted = preferences(profile, "preferredMajors");
        var tuitionLimit = AdmissionCatalog.number(profile, "maxTuition");
        notes.add("仅补充同批次、其他院校的普通类项目，" + (wanted.isEmpty() ? "限原有专业。" : "按档案专业偏好筛选，优先原有专业。"));
        if (!provinces.isEmpty()) notes.add("院校省份限定为" + String.join("、", provinces) + "。");
        if (!cities.isEmpty()) notes.add("院校城市限定为" + String.join("、", cities) + "。");
        if (tuitionLimit != null) notes.add("学费上限为 " + tuitionLimit + " 元，缺少学费信息的项目不纳入。");
        var candidates = new ArrayList<Candidate>();
        for (var target : catalog.targets()) {
            if (target.referenceOnly() || target.model() == null || !batch.equals(target.text("batch"))
                    || !"普通类".equals(target.group().program().project())
                    || schools.containsKey(target.text("schoolName")) || target.text("schoolName").isBlank()
                    || target.text("majorName").isBlank()) continue;
            boolean sameMajor = majors.contains(target.text("majorName"));
            if (wanted.isEmpty() ? !sameMajor : wanted.stream().noneMatch(target.text("majorName")::contains)) continue;
            if (!provinces.isEmpty() && !provinces.contains(target.text("schoolProvince"))) continue;
            if (!cities.isEmpty() && !AdmissionCatalog.cityMatches(target.text("city"),
                    target.text("schoolProvince"), cities)) continue;
            var tuition = AdmissionCatalog.number(target.row(), "tuition");
            if (tuitionLimit != null && (tuition == null || tuition > tuitionLimit)) continue;
            if (!"MATCH".equals(target.eligibility(plan.getCategory(), plan.getSubjectChoice(), tuitionLimit).status())) continue;
            var prediction = target.model().predict(plan.getRankNo(), plan.getScore(), settings);
            if (!"冲".equals(prediction.bucket())) candidates.add(new Candidate(target, prediction, sameMajor));
        }
        candidates.sort(Comparator.comparing(Candidate::sameMajor).reversed()
                .thenComparingDouble(c -> -c.prediction().combined())
                .thenComparing(c -> c.target().text("schoolName"))
                .thenComparing(c -> c.target().text("majorName"))
                .thenComparing(c -> c.target().text("majorGroup"))
                .thenComparing(c -> c.target().text("majorCode"))
                .thenComparing(c -> c.target().text("majorNote")));
        int added = 0;
        while (added < MAX_ADDITIONS) {
            var needs = needs(items.size() + added);
            if (needs.isEmpty()) return;
            Proposal next = null;
            for (var need : needs) {
                next = pick(need, candidates, evaluate);
                if (next != null) break;
            }
            if (next == null) break;
            ordered.add(next);
            schools.put(next.item().getSchoolName(), 1);
            counts.merge(next.item().getBucket(), 1, Integer::sum);
            added++;
        }
        if (!needs(items.size() + added).isEmpty()) {
            notes.add(added == MAX_ADDITIONS ? "本次最多增加 3 项，请继续检查梯度和院校分布。"
                    : "收录范围内没有更多同时符合梯度、专业、偏好和资格条件的其他院校，请手动核对。");
        }
    }

    private Proposal pick(Need need, List<Candidate> candidates, Consumer<VolunteerItem> evaluate) {
        // 同校既有保档又是唯一的稳档来源时，优先把该校留给稳档。
        String reserved = null;
        if ("保".equals(need.bucket()) && counts.getOrDefault("稳", 0) == 0) {
            var stableSchools = candidates.stream().filter(c -> "稳".equals(c.prediction().bucket()))
                    .map(c -> c.target().text("schoolName")).filter(name -> !schools.containsKey(name))
                    .distinct().limit(2).toList();
            if (stableSchools.size() == 1) reserved = stableSchools.get(0);
        }
        Proposal fallback = null;
        for (var candidate : candidates) {
            var t = candidate.target();
            if (!need.bucket().equals(candidate.prediction().bucket()) || schools.containsKey(t.text("schoolName"))) continue;
            VolunteerItem item = new VolunteerItem();
            item.setSchoolName(t.text("schoolName"));
            item.setMajorName(t.text("majorName"));
            item.setSchoolCode(t.text("schoolCode"));
            item.setMajorGroup(t.text("majorGroup"));
            item.setMajorCode(t.text("majorCode"));
            item.setMajorNote(t.text("majorNote"));
            item.setEnrollType(t.text("enrollType"));
            item.setBatch(t.text("batch"));
            // 与普通添加走同一套项目定位。缺少方向、代码等造成的歧义不能自动采用。
            evaluate.accept(item);
            if (!verified(item) || !need.bucket().equals(item.getBucket())) continue;
            var proposal = new Proposal(null, item, need.reason() + (candidate.sameMajor() ? "，与已有专业相同" : "，符合专业偏好"),
                    t.text("schoolProvince"), t.text("city"), AdmissionCatalog.number(t.row(), "tuition"));
            if (!item.getSchoolName().equals(reserved)) return proposal;
            if (fallback == null) fallback = proposal;
        }
        return fallback;
    }

    private static List<String> preferences(Map<String, Object> profile, String key) {
        return Arrays.stream(AdmissionCatalog.value(profile, key).split("[,，、;；\\s]+"))
                .filter(s -> !s.isBlank()).distinct().toList();
    }
}
