package com.linfan.gaokao.recommend.service;

import com.linfan.gaokao.common.BizException;
import com.linfan.gaokao.recommend.entity.VolunteerItem;
import com.linfan.gaokao.recommend.entity.VolunteerPlan;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.springframework.stereotype.Service;

import java.awt.Color;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 志愿方案 PDF 导出。
 *
 * 使用 PDFBox 3 + 系统中文字体（simhei/微软雅黑/文泉驿）嵌入，输出真正的 PDF 文件，
 * 不再依赖浏览器打印。页面为横向 A4，包含方案基本信息、风险评估摘要和志愿表。
 */
@Service
public class PlanPdfService {

    private static final float PAGE_WIDTH = 842f;
    private static final float PAGE_HEIGHT = 595f;
    private static final float MARGIN = 30f;
    private static final float CONTENT_WIDTH = PAGE_WIDTH - MARGIN * 2;
    private static final float[] COL_WIDTHS = {30f, 130f, 140f, 60f, 130f, 60f, 40f, 70f, 122f};
    private static final String[] HEADERS = {"序号", "院校名称", "专业名称", "批次", "选科要求",
            "录取概率", "分档", "预测门槛", "备注"};
    private static final Color HEADER_BG = new Color(232, 240, 250);
    private static final Color ROW_BG = new Color(248, 250, 252);
    private static final Color GRID = new Color(190, 198, 210);
    private static final Color TEXT = new Color(40, 44, 52);
    private static final Color MUTED = new Color(110, 116, 128);

    /**
     * 生成方案 PDF 字节数组。
     */
    public byte[] export(VolunteerPlan plan, List<VolunteerItem> items, Map<String, Object> assessment) {
        Path fontPath = findChineseFont();
        try (PDDocument document = new PDDocument()) {
            document.getDocumentInformation().setTitle("高考志愿方案 - " + safe(plan.getName()));
            document.getDocumentInformation().setAuthor("高考志愿辅助填报系统");
            PDFont font = loadFont(document, fontPath);
            PageWriter writer = new PageWriter(document, font, plan, assessment);
            writer.drawSummary();
            writer.drawTable(items == null ? List.of() : items);
            writer.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        } catch (IOException e) {
            throw new BizException("PDF 导出失败，请稍后重试");
        }
    }

    private PDFont loadFont(PDDocument document, Path fontPath) throws IOException {
        try (FileInputStream in = new FileInputStream(fontPath.toFile())) {
            // 第三个参数 true：按实际使用字符做字体子集，避免把 10MB 字体全部嵌入
            return PDType0Font.load(document, in, true);
        }
    }

    private Path findChineseFont() {
        String custom = System.getenv("PDF_FONT_PATH");
        List<String> candidates = new ArrayList<>();
        if (custom != null && !custom.isBlank()) {
            candidates.add(custom.trim());
        }
        candidates.add("C:/Windows/Fonts/simhei.ttf");
        candidates.add("C:/Windows/Fonts/simkai.ttf");
        candidates.add("C:/Windows/Fonts/Deng.ttf");
        candidates.add("/usr/share/fonts/truetype/wqy/wqy-zenhei.ttc");
        candidates.add("/usr/share/fonts/opentype/noto/NotoSansCJK-Regular.ttc");
        for (String candidate : candidates) {
            Path path = Path.of(candidate);
            if (Files.isRegularFile(path) && !candidate.toLowerCase().endsWith(".ttc")) {
                return path;
            }
        }
        throw new BizException("未找到可用的中文字体，请设置 PDF_FONT_PATH 指向 .ttf 字体文件");
    }

    /**
     * 负责逐页绘制，内部维护当前页与 y 坐标。
     */
    private final class PageWriter {
        private final PDDocument document;
        private final PDFont font;
        private final VolunteerPlan plan;
        private final Map<String, Object> assessment;
        private PDPageContentStream content;
        private float y;
        private int pageNo;

        private PageWriter(PDDocument document, PDFont font, VolunteerPlan plan,
                           Map<String, Object> assessment) {
            this.document = document;
            this.font = font;
            this.plan = plan;
            this.assessment = assessment == null ? Map.of() : assessment;
        }

        private void drawSummary() throws IOException {
            newPage(true);
            text(20, MARGIN, y, "高考志愿方案");
            y -= 24;
            text(10, MARGIN, y, "高考志愿辅助填报系统 · 模拟方案，仅供参考");
            textRight(9, PAGE_WIDTH - MARGIN, y, "导出时间：" + java.time.LocalDateTime.now()
                    .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")));
            y -= 24;
            text(12, MARGIN, y, safe(plan.getName()));
            y -= 18;
            text(9, MARGIN, y, "省份：" + safe(plan.getProvince()) + "    年份：" + safe(plan.getExamYear())
                    + "    科类：" + safe(plan.getCategory()) + "    状态："
                    + ("CONFIRMED".equals(plan.getStatus()) ? "已确认" : "草稿"));
            y -= 15;
            text(9, MARGIN, y, "分数：" + safe(plan.getScore()) + "    位次：" + safe(plan.getRankNo())
                    + "    志愿数：" + (assessment.get("itemCount") == null ? 0 : assessment.get("itemCount"))
                    + "    风险等级：" + safe(assessment.get("riskLevel")));
            y -= 15;
            String probabilities = "—";
            Object probs = assessment.get("probabilities");
            if (probs instanceof Map<?, ?> map) {
                Object avg = map.get("average");
                Object coverage = map.get("coveragePercent");
                if (avg instanceof Number number) {
                    probabilities = String.format("%.1f%%", number.doubleValue() * 100);
                }
                if (coverage != null) {
                    probabilities += "    已评估覆盖率：" + coverage + "%";
                }
            }
            text(9, MARGIN, y, "平均录取概率：" + probabilities);
            y -= 15;
            Object gradient = assessment.get("gradient");
            String gradientText = "";
            if (gradient instanceof Map<?, ?> map) {
                gradientText = "冲：" + valueOrZero(map, "chong") + "    稳：" + valueOrZero(map, "wen")
                        + "    保：" + valueOrZero(map, "bao") + "    待评估：" + valueOrZero(map, "unknown")
                        + "    院校数 " + valueOrZero(map, "schoolCount")
                        + "    同校最高占比 " + valueOrZero(map, "maxSchoolSharePercent") + "%";
            }
            text(9, MARGIN, y, "冲稳保分布：" + (gradientText.isEmpty() ? "—" : gradientText));
            y -= 15;
            text(8, MARGIN, y, "模型版本 " + safe(plan.getModelVersion()) + "    数据版本 "
                    + safe(plan.getDataVersion()) + "    评估时间 " + safe(plan.getEvaluatedAt()));
            y -= 15;
            text(8, MARGIN, y, "说明：概率为基于近三年录取数据与正态近似的模型估计，仅供参考；正式填报请结合招生章程和个人规划。");
            y -= 16;
            drawTableHeader();
        }

        private void drawTableHeader() throws IOException {
            float x = MARGIN;
            content.setNonStrokingColor(HEADER_BG);
            content.addRect(MARGIN, y - 18, CONTENT_WIDTH, 18);
            content.fill();
            content.setStrokingColor(GRID);
            content.setLineWidth(0.6f);
            content.addRect(MARGIN, y - 18, CONTENT_WIDTH, 18);
            content.stroke();
            content.setNonStrokingColor(TEXT);
            text(9, MARGIN + 3, y - 13, HEADERS[0]);
            for (int i = 1; i < HEADERS.length; i++) {
                x += COL_WIDTHS[i - 1];
                text(9, x + 3, y - 13, HEADERS[i]);
            }
            y -= 18;
        }

        private void drawTable(List<VolunteerItem> items) throws IOException {
            if (items.isEmpty()) {
                text(10, MARGIN, y - 24, "暂无志愿");
                return;
            }
            int index = 1;
            for (VolunteerItem item : items) {
                List<List<String>> lines = new ArrayList<>();
                lines.add(wrap(String.valueOf(index++), COL_WIDTHS[0] - 6, 8));
                lines.add(wrap(safe(item.getSchoolName()), COL_WIDTHS[1] - 6, 8));
                lines.add(wrap(safe(item.getMajorName()) + (item.getMajorGroup() == null ? "" : " " + item.getMajorGroup())
                        + (item.getEnrollType() == null ? "" : " " + item.getEnrollType()), COL_WIDTHS[2] - 6, 8));
                lines.add(wrap(safe(item.getBatch()), COL_WIDTHS[3] - 6, 8));
                lines.add(wrap(safe(item.getSubjectRequirement()) + " " + safe(item.getEligibilityNote()), COL_WIDTHS[4] - 6, 8));
                lines.add(wrap(probability(item), COL_WIDTHS[5] - 6, 8));
                lines.add(wrap(safe(item.getBucket()), COL_WIDTHS[6] - 6, 8));
                lines.add(wrap(item.getPredictedRank() == null ? "—" : String.valueOf(item.getPredictedRank()),
                        COL_WIDTHS[7] - 6, 8));
                lines.add(wrap(safe(item.getRemark()), COL_WIDTHS[8] - 6, 8));
                int maxLines = 1;
                for (List<String> cell : lines) {
                    maxLines = Math.max(maxLines, cell.size());
                }
                float rowHeight = maxLines * 10.5f + 8f;
                if (y - rowHeight < 46) {
                    newPage(false);
                    drawTableHeader();
                }
                // 隔行浅底色
                if (index % 2 == 0) {
                    content.setNonStrokingColor(ROW_BG);
                    content.addRect(MARGIN, y - rowHeight, CONTENT_WIDTH, rowHeight);
                    content.fill();
                }
                content.setStrokingColor(GRID);
                content.setLineWidth(0.5f);
                content.addRect(MARGIN, y - rowHeight, CONTENT_WIDTH, rowHeight);
                content.stroke();
                float x = MARGIN;
                for (int i = 0; i < COL_WIDTHS.length; i++) {
                    List<String> cell = lines.get(i);
                    float lineY = y - 13;
                    for (String line : cell) {
                        text(8, x + 3, lineY, line);
                        lineY -= 10.5f;
                    }
                    x += COL_WIDTHS[i];
                    content.setStrokingColor(GRID);
                    content.moveTo(x, y);
                    content.lineTo(x, y - rowHeight);
                    content.stroke();
                }
                y -= rowHeight;
            }
        }

        private List<String> wrap(String value, float maxWidth, float fontSize) {
            List<String> lines = new ArrayList<>();
            String text = value == null || value.isEmpty() ? "—" : value;
            StringBuilder current = new StringBuilder();
            for (int i = 0; i < text.length(); i++) {
                char ch = text.charAt(i);
                String candidate = current + String.valueOf(ch);
                float width;
                try {
                    width = font.getStringWidth(candidate) / 1000f * fontSize;
                } catch (Exception e) {
                    width = maxWidth;
                }
                if (width > maxWidth && current.length() > 0) {
                    lines.add(current.toString());
                    if (lines.size() >= 4) {
                        String last = lines.get(3);
                        lines.set(3, last.length() > 1 ? last.substring(0, last.length() - 1) + "…" : last + "…");
                        return lines;
                    }
                    current = new StringBuilder(String.valueOf(ch));
                } else {
                    current.append(ch);
                }
            }
            if (current.length() > 0) {
                lines.add(current.toString());
            }
            if (lines.isEmpty()) {
                lines.add("—");
            }
            return lines;
        }

        private String probability(VolunteerItem item) {
            if (item.getProbability() == null) {
                return "待评估";
            }
            return item.getProbability().multiply(java.math.BigDecimal.valueOf(100))
                    .setScale(1, java.math.RoundingMode.HALF_UP) + "%";
        }

        private void newPage(boolean first) throws IOException {
            closeContent();
            PDPage page = new PDPage(new PDRectangle(PAGE_WIDTH, PAGE_HEIGHT));
            document.addPage(page);
            content = new PDPageContentStream(document, page);
            pageNo++;
            y = PAGE_HEIGHT - MARGIN;
            if (!first) {
                text(10, MARGIN, y, safe(plan.getName()) + " · 志愿表（续）");
                y -= 20;
            }
            // 页脚
            text(8, MARGIN, 18, "第 " + pageNo + " 页 · 高考志愿辅助填报系统 · 概率为模型估计，仅供参考");
        }

        private void finish() throws IOException {
            closeContent();
        }

        private void closeContent() throws IOException {
            if (content != null) {
                content.close();
                content = null;
            }
        }

        private void text(float size, float x, float yPos, String value) throws IOException {
            if (value == null || value.isEmpty()) {
                return;
            }
            showText(x, yPos, value, size, TEXT);
        }

        private void textRight(float size, float rightX, float yPos, String value) throws IOException {
            if (value == null || value.isEmpty()) {
                return;
            }
            float width = font.getStringWidth(value) / 1000f * size;
            showText(rightX - width, yPos, value, size, MUTED);
        }

        private void showText(float x, float yPos, String value, float size, Color color) throws IOException {
            content.setNonStrokingColor(color);
            content.beginText();
            content.setFont(font, size);
            content.newLineAtOffset(x, yPos);
            content.showText(value);
            content.endText();
        }
    }

    private static String safe(Object value) {
        return value == null ? "—" : String.valueOf(value);
    }

    private static Object valueOrZero(Map<?, ?> map, String key) {
        Object value = map.get(key);
        return value == null ? 0 : value;
    }
}
