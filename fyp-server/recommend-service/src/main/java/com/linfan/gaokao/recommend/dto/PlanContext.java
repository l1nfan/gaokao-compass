package com.linfan.gaokao.recommend.dto;

/** 从推荐页添加到已有草稿时，在锁内核对生成推荐时的考生、成绩和选科。 */
public record PlanContext(String province, Integer examYear, String category, Integer score, Integer rankNo,
                          Long studentUserId, String subjectChoice) {}
