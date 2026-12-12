package com.linfan.gaokao.common;

/** 当前数据集使用的高考总分上限。 */
public final class ScoreLimits {
    private ScoreLimits() {
    }

    public static int maxScoreFor(String province) {
        return province != null && "海南".equals(province.trim()) ? 900 : 750;
    }

    public static void validate(String province, Integer score) {
        int max = maxScoreFor(province);
        if (score != null && (score < 0 || score > max)) {
            throw new BizException("分数不合法：应在 0~" + max + " 之间");
        }
    }
}
