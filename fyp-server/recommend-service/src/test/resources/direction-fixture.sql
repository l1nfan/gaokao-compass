INSERT INTO enrollment_plan (province, exam_year, category, batch, school_name, school_code,
                             major_name, major_code, major_group, major_note, enroll_type) VALUES
    ('广东',2027,'物理类','本科批','测试大学','1001','数学','01','（211）','（创新班）；住宿费待定','普通类'),
    ('广东',2027,'物理类','本科批','测试大学','1001','数学','02','（212）','（卓越班）','普通类'),
    ('广东',2027,'物理类','本科批','测试大学','1001','数学','02','（212）','（特色班）','普通类'),
    ('广东',2027,'物理类','本科批','测试大学','1001','数学','03','（212）','（实验班）','普通类');
INSERT INTO major_admission_score (province, exam_year, category, batch, school_name, school_code,
        major_name, major_code, major_group, major_note, min_score, min_rank) VALUES
    ('广东',2027,'物理类','本科批','测试大学','1001','数学（创新班）','01','211',NULL,610,30200),
    ('广东',2027,'物理类','本科批','测试大学','1001','数学（卓越班）','02','212',NULL,612,27000),
    ('广东',2027,'物理类','本科批','测试大学','1001','数学（实验班）','03','212','地方专项',615,26300),
    ('广东',2027,'物理类','本科批','测试大学','1001','数学（实验班）','99','212',NULL,616,26600);
