package com.linfan.gaokao.recommend.service;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 只对能够完整识别的选科规则做确定性判断。另有资格要求时保留人工核验提示。 */
record Eligibility(String status, String note) {
    private static final Pattern SUBJECT = Pattern.compile("物理|历史|化学|生物|地理|政治|技术");
    private static final Pattern RULE_WORDS = Pattern.compile(
            "[、,，/／+或和()（）]|[23]选1|[123]?科?必选|均须选考|选考|必须|均须");
    private static final Pattern NON_SUBJECT = Pattern.compile(
            "限招|只招|不招|色盲|色弱|体检|身高|视力|政审|面试|外语|单科|英语|语种|户籍|性别|专项|定向|公费|免费师范|免费医学|民族班|预科|军士|综合评价");
    private static final Pattern EXPENSIVE = Pattern.compile(
            "中外|国际班|国际创新|国际课程|学分互认|高收费|高学费|双学位项目|合作办学|境外|海外");
    private static final Pattern PROJECT = Pattern.compile(
            "地方专项|高校专项|国家专项|专项|定向|公费师范|免费师范|免费医学|民族班|预科|军士|综合评价|协同培养");

    static String project(String enrollType, String description) {
        String raw = text(enrollType) + " " + text(description);
        // 历史录取明细没有 enroll_type，需以备注中的资格限定和计划的招生类型交叉识别。
        if (raw.contains("少数民族") || raw.contains("民族班")) return "民族班";
        if (EXPENSIVE.matcher(raw).find()) return "合作或高收费";
        Matcher m = PROJECT.matcher(raw);
        if (m.find()) return m.group();
        return enrollType == null || enrollType.isBlank() || enrollType.startsWith("普通") ? "普通类" : enrollType;
    }

    static boolean restricted(String project) {
        return switch (project) {
            case "地方专项", "高校专项", "国家专项", "专项", "民族班", "预科", "军士", "综合评价",
                    "公费师范", "免费师范", "免费医学", "定向" -> true;
            default -> false;
        };
    }

    static Eligibility check(String category, String choice, String requirement, String type, String note,
                             boolean historical, boolean unknownTuition) {
        String raw = normalize(requirement);
        Set<String> selected = subjects(normalize(choice));
        String first = "物理类".equals(category) ? "物理" : "历史类".equals(category) ? "历史" : null;
        if (first != null && (selected.contains("物理".equals(first) ? "历史" : "物理")
                || selected.size() == 3 && !selected.contains(first))) {
            return new Eligibility("MISMATCH", "所选科目与考试科类不一致");
        }
        if (first != null) selected.add(first);
        if (selected.size() > 3) return new Eligibility("MISMATCH", "选考科目超过三门，请重新选择");
        if (historical) return new Eligibility("UNKNOWN", "仅有历史录取记录，请核对当年招生计划和选科要求");
        if (raw.isEmpty()) return new Eligibility("UNKNOWN", "该计划未提供选科要求");
        if (raw.startsWith("首选")) {
            int index = raw.indexOf("再选");
            if (index < 0) return new Eligibility("UNKNOWN", "请核对选科要求");
            String must = raw.substring(2, index).replace("，", "").replace(",", "");
            if (!"不限".equals(must) && !selected.contains(must)) {
                return new Eligibility(first != null && ("物理".equals(must) || "历史".equals(must))
                        ? "MISMATCH" : "UNKNOWN", "请核对首选科目要求");
            }
            raw = raw.substring(index + 2);
        }
        if (!raw.equals("不限") && !raw.equals("不提科目要求")) {
            Set<String> needed = subjects(raw);
            boolean any = raw.contains("选1") || raw.contains("或");
            String rest = RULE_WORDS.matcher(SUBJECT.matcher(raw).replaceAll("")).replaceAll("");
            if (!rest.isEmpty() || needed.isEmpty() || (!any && needed.size() > 1 && !raw.contains("必选")
                    && !raw.contains("均须") && !raw.contains("+") && !raw.contains("和"))) {
                return new Eligibility("UNKNOWN", "选科规则需要人工核验");
            }
            boolean ok = any ? needed.stream().anyMatch(selected::contains) : selected.containsAll(needed);
            if (selected.size() != 3) return new Eligibility("UNKNOWN", "请补全三门选科后核验");
            if (!ok) return new Eligibility("MISMATCH", "选科不符合计划要求");
        }
        if (NON_SUBJECT.matcher(text(type) + text(note)).find() || !"普通类".equals(project(type, note))) {
            return new Eligibility("UNKNOWN", "选科符合，另有项目或资格要求，请查看招生备注和章程");
        }
        if (unknownTuition) return new Eligibility("UNKNOWN", "选科符合，学费未公布，需核对预算");
        return new Eligibility("MATCH", "符合已知选科要求，其他条件以招生章程为准");
    }

    static Set<String> subjects(String s) {
        Set<String> values = new LinkedHashSet<>();
        Matcher m = SUBJECT.matcher(normalize(s));
        while (m.find()) values.add(m.group());
        return values;
    }

    private static String normalize(String s) {
        return text(s).replace("思想政治", "政治").replace("生物学", "生物").replace(" ", "");
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }
}
