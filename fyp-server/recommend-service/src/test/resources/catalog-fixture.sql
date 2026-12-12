-- 目标年有同校同专业的不同批次、专业组、收费项目，以及没有历史的新专业。
INSERT INTO sys_config VALUES
  ('data.version', 'gd-v1'), ('probability.threshold.wen', '0.10'), ('probability.threshold.bao', '0.99');
INSERT INTO dataset_coverage VALUES ('广东', 2026, '物理类', 'plan', 'PARTIAL');
INSERT INTO parent_binding VALUES (4, 1, 1), (4, 2, 1), (4, 3, 0);
INSERT INTO student_profile(user_id, province, exam_year, category, score, rank_no, subject_choice, preferred_majors, max_tuition)
VALUES (2, '广东', 2026, '物理类', 500, 181001, '物理+生物+政治', '数学', 6000);
UPDATE student_profile SET subject_choice = '物理+化学+生物' WHERE user_id = 1;
INSERT INTO university VALUES ('测试大学', '广东', '深圳', 1, 1);
INSERT INTO enrollment_plan VALUES
 ('广东', 2026, '物理类', '本科批', '测试大学', '数学', '1001', '01', '（211）', '普通类', NULL, '首选物理，再选化学', 3, 5000),
 ('广东', 2026, '物理类', '本科批', '测试大学', '数学', '1001', '02', '（212）', '普通类', NULL, '首选物理，再选不限', 5, 5000),
 ('广东', 2026, '物理类', '本科批', '测试大学', '数学', '1001', '03', '（211）', '中外合作办学', NULL, '首选物理，再选化学', 1, 80000),
 ('广东', 2026, '物理类', '本科提前批', '测试大学', '数学', '1001', '04', '（211）', '普通类', '需体检面试', '首选物理，再选不限', 1, 9000),
 ('广东', 2026, '物理类', '本科批', '测试大学', '新专业', '1001', '05', '（215）', '普通类', NULL, '首选物理，再选不限', 1, NULL);
UPDATE major_admission_score SET major_group = '（211）' WHERE major_name = '数学';
INSERT INTO major_admission_score (province, exam_year, category, batch, school_name, major_name, min_rank, min_score, major_group, major_note)
VALUES
 ('广东', 2024, '物理类', '本科批', '测试大学', '数学', 10000, 650, '（212）', NULL),
 ('广东', 2025, '物理类', '本科批', '测试大学', '数学', 12000, 640, '（212）', NULL),
 ('广东', 2025, '物理类', '本科批', '测试大学', '数学', 21000, 630, '（211）', '实验班'),
 ('广东', 2024, '物理类', '本科批', '测试大学', '数学', 90000, 540, '（211）', '中外合作'),
 ('广东', 2025, '物理类', '本科批', '测试大学', '数学', 95000, 530, '（211）', '中外合作'),
 ('广东', 2024, '物理类', '本科提前批', '测试大学', '数学', 18000, 620, '（211）', NULL),
 ('广东', 2025, '物理类', '本科提前批', '测试大学', '数学', 17500, 624, '（211）', NULL),
 ('广东', 2026, '物理类', '本科批', '测试大学', '数学', 32000, 599, '（211）', NULL),
 ('广东', 2026, '物理类', '本科批', '测试大学', '数学', 11000, 642, '（212）', NULL);
