-- 独立 H2 数据库，列名与生产 Mapper 一致。每个测试重新初始化。
DROP ALL OBJECTS;
CREATE TABLE volunteer_plan (
    id BIGINT AUTO_INCREMENT PRIMARY KEY, user_id BIGINT, name VARCHAR(64), province VARCHAR(16),
    exam_year INT, category VARCHAR(32), score INT, rank_no INT, status VARCHAR(16),
    subject_choice VARCHAR(64), student_user_id BIGINT, model_version VARCHAR(128), data_version VARCHAR(128), evaluated_at TIMESTAMP,
    remark VARCHAR(255), share_code VARCHAR(16), share_created_at TIMESTAMP, created_at TIMESTAMP, updated_at TIMESTAMP
);
CREATE TABLE volunteer_item (
    id BIGINT AUTO_INCREMENT PRIMARY KEY, plan_id BIGINT, sort_order INT, school_name VARCHAR(128),
    school_code VARCHAR(16), major_name VARCHAR(128), major_group VARCHAR(32), batch VARCHAR(32),
    subject_requirement VARCHAR(64), probability DECIMAL(5,4), bucket VARCHAR(8), predicted_rank INT,
    major_code VARCHAR(32), enroll_type VARCHAR(64), major_note TEXT, eligibility VARCHAR(16), eligibility_note VARCHAR(255),
    reference_only BOOLEAN, history_scope VARCHAR(64), evaluation_reason VARCHAR(255),
    remark VARCHAR(255), created_at TIMESTAMP, updated_at TIMESTAMP
);
CREATE TABLE student_profile (
    user_id BIGINT, province VARCHAR(16), exam_year INT, category VARCHAR(32), subject_choice VARCHAR(64),
    score INT, rank_no INT, target_batch VARCHAR(32), preferred_provinces VARCHAR(255),
    preferred_majors VARCHAR(255), preferred_cities VARCHAR(255), max_tuition INT, preference_note VARCHAR(255)
);
INSERT INTO student_profile(user_id, province, exam_year, category, score, rank_no)
VALUES (1, '广东', 2026, '物理类', 600, 30000);
CREATE TABLE score_ranking (
    province VARCHAR(16), exam_year INT, category VARCHAR(32), batch VARCHAR(32), control_line INT,
    score VARCHAR(20), score_value INT, segment_count INT, cumulative_count INT, rank_range VARCHAR(20)
);
INSERT INTO score_ranking VALUES
    ('广东', 2026, '物理类', '本科批', 425, '600', 600, 910, 30891, '29982-30891'),
    ('广东', 2026, '物理类', '本科批', 425, '500', 500, 1010, 181455, '180446-181455');
CREATE TABLE sys_config (config_key VARCHAR(64), config_value VARCHAR(255));
CREATE TABLE major_admission_score (
    province VARCHAR(16), exam_year INT, category VARCHAR(32), batch VARCHAR(32),
    school_name VARCHAR(128), major_name VARCHAR(128), min_rank INT, min_score INT,
    school_code VARCHAR(16), major_code VARCHAR(16), major_group VARCHAR(32), school_province VARCHAR(16), is_985 INT, is_211 INT,
    major_note VARCHAR(255), subject_requirement VARCHAR(64)
);
INSERT INTO major_admission_score(province, exam_year, category, batch, school_name, major_name, min_rank, min_score)
VALUES ('广东', 2024, '物理类', '本科批', '测试大学', '数学', 30100, 600),
       ('广东', 2025, '物理类', '本科批', '测试大学', '数学', 30700, 599),
       ('广东', 2024, '物理类', '本科批', '测试大学', '统计学', 31000, 599),
       ('广东', 2025, '物理类', '本科批', '测试大学', '统计学', 32000, 598);

CREATE TABLE parent_binding (parent_user_id BIGINT, student_user_id BIGINT, status INT);
CREATE TABLE enrollment_plan (
    province VARCHAR(16), exam_year INT, category VARCHAR(32), batch VARCHAR(32),
    school_name VARCHAR(128), major_name VARCHAR(128), school_code VARCHAR(16), major_code VARCHAR(16),
    major_group VARCHAR(32), enroll_type VARCHAR(64), major_note VARCHAR(512), subject_requirement VARCHAR(64),
    plan_count INT, tuition INT
);
CREATE TABLE university (school_name VARCHAR(128), province VARCHAR(16), city VARCHAR(64), is_985 INT, is_211 INT,
                         new_school_name VARCHAR(128), ownership VARCHAR(32), address VARCHAR(255), website VARCHAR(255));
CREATE TABLE admission_mapping (
    province VARCHAR(16), category VARCHAR(32), target_year INT, history_year INT,
    target_school VARCHAR(128), target_major VARCHAR(128), target_batch VARCHAR(32), target_group VARCHAR(32),
    history_school VARCHAR(128), history_major VARCHAR(128), history_batch VARCHAR(32), history_group VARCHAR(32),
    project VARCHAR(64), source_note VARCHAR(255), verified INT
);
CREATE TABLE dataset_coverage (province VARCHAR(16), exam_year INT, category VARCHAR(32), dataset VARCHAR(24), status VARCHAR(16));
