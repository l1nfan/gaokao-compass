package com.linfan.gaokao.recommend.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.node.TextNode;

import java.text.Normalizer;
import java.util.regex.Pattern;

/** 对出站内容逐个字符串处理，保留数字类型的成绩、位次和模型结果。 */
final class AiPrivacy {
    private static final String MASK = "[已隐藏]";
    private static final Pattern PERSONAL_LABEL = Pattern.compile(
            "(?:姓名|名字|我叫|本人叫|联系人|用户名|账号|微信号?|QQ号?|手机号?|电话|联系方法|联系方式|"
                    + "身份证号?|证件号|准考证号|考生号|家庭住址|家庭地址|住址|邮箱)"
                    + "\\s*(?:是|为|叫)?\\s*[:=]?\\s*[^,，。；;、!！?？\\n]{1,100}",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern EMAIL = Pattern.compile("[a-zA-Z0-9._%+-]{1,128}@[a-zA-Z0-9.-]{1,253}");
    private static final Pattern NUMBER = Pattern.compile(
            "(?:\\+?86[\\s-]*)?1[3-9](?:[\\s-]*\\d){9}|\\d(?:[\\s-]*\\d){7,}[Xx]?");

    private AiPrivacy() {}

    static String redact(String input) {
        String normalized = Normalizer.normalize(input, Normalizer.Form.NFKC).replaceAll("\\p{Cf}", "");
        String masked = PERSONAL_LABEL.matcher(normalized).replaceAll(MASK);
        masked = EMAIL.matcher(masked).replaceAll(MASK);
        return NUMBER.matcher(masked).replaceAll(MASK);
    }

    static String json(ObjectMapper mapper, Object context) throws JsonProcessingException {
        return mapper.writeValueAsString(redactTree(mapper.valueToTree(context)));
    }

    private static JsonNode redactTree(JsonNode node) {
        if (node.isTextual()) {
            return TextNode.valueOf(redact(node.textValue()));
        }
        if (node instanceof ObjectNode object) {
            object.fields().forEachRemaining(entry -> entry.setValue(redactTree(entry.getValue())));
        } else if (node instanceof ArrayNode array) {
            for (int i = 0; i < array.size(); i++) {
                array.set(i, redactTree(array.get(i)));
            }
        }
        return node;
    }
}
