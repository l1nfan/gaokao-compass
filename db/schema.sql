-- =====================================================================
-- 高考志愿辅助填报系统 - 数据库建表脚本
-- 数据库：MySQL 8.0+ / utf8mb4
-- 说明：仅包含数据域表（由 gaokao arrow 数据集导入），
--       用户/角色/志愿方案等业务表在任务3、6、9中另行设计。
-- 省份统一存储中文名（如"河南"），导入脚本负责拼音映射。
-- =====================================================================

CREATE DATABASE IF NOT EXISTS gaokao
  DEFAULT CHARACTER SET utf8mb4
  COLLATE utf8mb4_general_ci;

USE gaokao;

-- ---------------------------------------------------------------------
-- 1. 院校基础信息表（来源：universities_with_grad_rate_ds，约 3.2k 行）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS university;
CREATE TABLE university (
  id                   BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  school_name          VARCHAR(128) NOT NULL                COMMENT '学校名称（原名称）',
  new_school_name      VARCHAR(128) DEFAULT NULL            COMMENT '新院校名称（更名后）',
  rank_no              INT UNSIGNED   DEFAULT NULL          COMMENT '综合排名',
  province             VARCHAR(16)  NOT NULL                COMMENT '所在省',
  city                 VARCHAR(64)  DEFAULT NULL            COMMENT '城市',
  school_type          VARCHAR(32)  DEFAULT NULL            COMMENT '类型（综合/理工/医药…）',
  affiliation          VARCHAR(64)  DEFAULT NULL            COMMENT '隶属单位',
  is_985               TINYINT(1)   NOT NULL DEFAULT 0      COMMENT '是否985',
  is_211               TINYINT(1)   NOT NULL DEFAULT 0      COMMENT '是否211',
  top_uni_class        VARCHAR(32)  DEFAULT NULL            COMMENT '一流大学建设类别',
  is_art               TINYINT(1)   NOT NULL DEFAULT 0      COMMENT '是否艺术类院校',
  key_level            VARCHAR(16)  DEFAULT NULL            COMMENT '国重/省重',
  ownership            VARCHAR(16)  NOT NULL                COMMENT '公私性质（公办/民办…）',
  edu_level            VARCHAR(16)  NOT NULL                COMMENT '本科/专科',
  grad_rate            VARCHAR(16)  DEFAULT NULL            COMMENT '保研率（原始字符串如"56%"）',
  national_special_major  TEXT      DEFAULT NULL            COMMENT '国家特色专业（分号分隔）',
  provincial_special_major TEXT     DEFAULT NULL            COMMENT '省特色专业（分号分隔）',
  is_national_key      TINYINT(1)   NOT NULL DEFAULT 0      COMMENT '是否国重点',
  world_class          VARCHAR(32)  DEFAULT NULL            COMMENT '世界一流标识',
  is_double_first      TINYINT(1)   NOT NULL DEFAULT 0      COMMENT '是否双一流',
  master_point_count   INT UNSIGNED DEFAULT NULL            COMMENT '硕士点数',
  doctor_point_count   INT UNSIGNED DEFAULT NULL            COMMENT '博士点数',
  founded_year         VARCHAR(16)  DEFAULT NULL            COMMENT '成立时间',
  female_ratio         DECIMAL(5,2) DEFAULT NULL            COMMENT '女生比例(%)',
  male_ratio           DECIMAL(5,2) DEFAULT NULL            COMMENT '男生比例(%)',
  phone                VARCHAR(64)  DEFAULT NULL            COMMENT '招办电话',
  email                VARCHAR(128) DEFAULT NULL            COMMENT '电子邮箱',
  address              VARCHAR(255) DEFAULT NULL            COMMENT '通讯地址',
  website              VARCHAR(255) DEFAULT NULL            COMMENT '官网',
  discipline_eval      MEDIUMTEXT   DEFAULT NULL            COMMENT '学科评估结果（原始JSON片段）',
  intro                MEDIUMTEXT   DEFAULT NULL            COMMENT '大学简介',
  PRIMARY KEY (id),
  KEY idx_school_name (school_name),
  KEY idx_province    (province),
  KEY idx_level_own   (edu_level, ownership)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='院校基础信息';

-- ---------------------------------------------------------------------
-- 2. 院校录取分数表（来源：school_admission_score_ds，约 53 万行）
--    粒度：院校×专业组×批次×科类×招生类型×年份×考生省份
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS school_admission_score;
CREATE TABLE school_admission_score (
  id                   BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  exam_year            SMALLINT UNSIGNED NOT NULL           COMMENT '年份',
  school_name          VARCHAR(128) NOT NULL                COMMENT '院校名称',
  school_code          VARCHAR(16)  DEFAULT NULL            COMMENT '院校代码（考试院编码）',
  category             VARCHAR(32)  NOT NULL                COMMENT '科类（物理类/历史类/理科/文科/综合…）',
  batch                VARCHAR(32)  NOT NULL                COMMENT '批次',
  enroll_type          VARCHAR(64)  NOT NULL                COMMENT '招生类型（普通类/中外合作…）',
  major_group          VARCHAR(32)  DEFAULT NULL            COMMENT '专业组（如"（102）"）',
  subject_requirement  VARCHAR(64)  DEFAULT NULL            COMMENT '选科要求',
  plan_count           INT UNSIGNED DEFAULT NULL            COMMENT '本组计划人数',
  filed_count          INT UNSIGNED DEFAULT NULL            COMMENT '本组投档人数，零投档不产生最低分',
  enroll_count         INT UNSIGNED DEFAULT NULL            COMMENT '录取人数',
  min_score            SMALLINT UNSIGNED DEFAULT NULL       COMMENT '最低分数',
  min_rank             INT UNSIGNED DEFAULT NULL            COMMENT '最低分位（位次）',
  batch_line_diff      SMALLINT     DEFAULT NULL            COMMENT '批次线差（最低分-批次线）',
  school_province      VARCHAR(16)  NOT NULL                COMMENT '学校所在省份',
  school_nature        VARCHAR(16)  DEFAULT NULL            COMMENT '学校性质（公办/民办…）',
  is_985               TINYINT(1)   NOT NULL DEFAULT 0      COMMENT '是否985',
  is_211               TINYINT(1)   NOT NULL DEFAULT 0      COMMENT '是否211',
  province             VARCHAR(16)  NOT NULL                COMMENT '考生省份',
  PRIMARY KEY (id),
  KEY idx_prov_year_cat (province, exam_year, category),
  KEY idx_school        (school_name),
  KEY idx_score         (min_score),
  KEY idx_rank          (min_rank),
  KEY idx_batch         (batch)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='院校（专业组）录取分数';

-- ---------------------------------------------------------------------
-- 3. 专业录取分数表（来源：major_admission_score_ds，约 252 万行）
--    粒度：专业×院校×批次×科类×年份×考生省份
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS major_admission_score;
CREATE TABLE major_admission_score (
  id                   BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  exam_year            SMALLINT UNSIGNED NOT NULL           COMMENT '年份',
  school_name          VARCHAR(128) NOT NULL                COMMENT '院校名称',
  school_code          VARCHAR(16)  DEFAULT NULL            COMMENT '院校代码',
  category             VARCHAR(32)  NOT NULL                COMMENT '科类',
  batch                VARCHAR(32)  NOT NULL                COMMENT '批次',
  major_name           VARCHAR(128) NOT NULL                COMMENT '专业名称',
  major_code           VARCHAR(16)  DEFAULT NULL            COMMENT '专业代码',
  major_group          VARCHAR(32)  DEFAULT NULL            COMMENT '所属专业组',
  major_note           VARCHAR(512) DEFAULT NULL            COMMENT '专业备注',
  subject_requirement  VARCHAR(64)  DEFAULT NULL            COMMENT '选科要求',
  enroll_count         INT UNSIGNED DEFAULT NULL            COMMENT '录取人数',
  min_score            SMALLINT UNSIGNED DEFAULT NULL       COMMENT '最低分数',
  min_rank             INT UNSIGNED DEFAULT NULL            COMMENT '最低位次',
  school_province      VARCHAR(16)  NOT NULL                COMMENT '学校所在省份',
  school_nature        VARCHAR(16)  DEFAULT NULL            COMMENT '学校性质',
  is_985               TINYINT(1)   NOT NULL DEFAULT 0      COMMENT '是否985',
  is_211               TINYINT(1)   NOT NULL DEFAULT 0      COMMENT '是否211',
  province             VARCHAR(16)  NOT NULL                COMMENT '考生省份',
  PRIMARY KEY (id),
  KEY idx_prov_year    (province, exam_year),
  KEY idx_school       (school_name),
  KEY idx_major        (major_name),
  KEY idx_rank         (min_rank),
  KEY idx_score        (min_score)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='专业录取分数';

-- ---------------------------------------------------------------------
-- 4. 招生计划表（来源：enrollment_plan_ds，约 657 万行）
--    粒度：专业×院校×批次×科类×招生类型×年份×考生省份
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS enrollment_plan;
CREATE TABLE enrollment_plan (
  id                   BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  exam_year            SMALLINT UNSIGNED NOT NULL           COMMENT '年份',
  school_name          VARCHAR(128) NOT NULL                COMMENT '院校名称',
  school_code          VARCHAR(16)  DEFAULT NULL            COMMENT '院校代码',
  category             VARCHAR(32)  NOT NULL                COMMENT '科类',
  batch                VARCHAR(32)  NOT NULL                COMMENT '批次',
  enroll_type          VARCHAR(64)  NOT NULL                COMMENT '招生类型',
  major_name           VARCHAR(128) NOT NULL                COMMENT '专业名称',
  major_code           VARCHAR(16)  DEFAULT NULL            COMMENT '专业代码',
  major_group          VARCHAR(32)  DEFAULT NULL            COMMENT '所属专业组',
  major_note           VARCHAR(512) DEFAULT NULL            COMMENT '专业备注',
  subject_requirement  VARCHAR(64)  DEFAULT NULL            COMMENT '选科要求',
  plan_count           INT UNSIGNED DEFAULT NULL            COMMENT '招生人数',
  duration_years       VARCHAR(16)  DEFAULT NULL            COMMENT '学制（如"三年"/"四年"，含少量非数值）',
  tuition              INT UNSIGNED DEFAULT NULL            COMMENT '学费(元/年)',
  province             VARCHAR(16)  NOT NULL                COMMENT '考生省份',
  PRIMARY KEY (id),
  KEY idx_prov_year    (province, exam_year),
  KEY idx_school       (school_name),
  KEY idx_major        (major_name),
  KEY idx_batch        (batch)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='招生计划';

-- ---------------------------------------------------------------------
-- 4.1 专业聚合统计表（派生表，供专业检索在“无筛选条件”时快速分页）
--     数据来源：enrollment_plan 按专业名预聚合；
--     刷新方式：scripts/refresh_major_stats.py（数据导入/去重后需执行）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS major_stats;
CREATE TABLE major_stats (
  major_name   VARCHAR(128) NOT NULL                COMMENT '专业名称',
  school_count INT UNSIGNED NOT NULL                COMMENT '开设院校数（全局去重）',
  plan_total   BIGINT UNSIGNED NOT NULL             COMMENT '招生计划总数',
  avg_tuition  INT UNSIGNED DEFAULT NULL            COMMENT '平均学费(元/年)',
  updated_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (major_name),
  KEY idx_school_count (school_count),
  KEY idx_plan_total   (plan_total)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='专业聚合统计（派生表）';

-- ---------------------------------------------------------------------
-- 5. 一分一段表（来源：score_ranking_ds，约 11.7 万行）
--    粒度：分数×科类×批次×年份×省份；含批次控制线与历史同位次得分
--    说明：批次为空的行是该省该科类的一分一段（不分批次），
--          批次非空的行携带批次控制线信息。
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS score_ranking;
CREATE TABLE score_ranking (
  id                   BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  exam_year            SMALLINT UNSIGNED NOT NULL           COMMENT '年份',
  category             VARCHAR(32)  NOT NULL                COMMENT '科类',
  batch                VARCHAR(32)  DEFAULT NULL            COMMENT '批次（空=一分一段行）',
  control_line         SMALLINT UNSIGNED DEFAULT NULL       COMMENT '批次控制线(分)',
  score                VARCHAR(16)  NOT NULL                COMMENT '分数（可能为"698-750"区间段）',
  score_value          SMALLINT UNSIGNED DEFAULT NULL       COMMENT '分数数值（区间取下限，便于索引查询）',
  segment_count        INT UNSIGNED NOT NULL                COMMENT '本段人数',
  cumulative_count     INT UNSIGNED NOT NULL                COMMENT '累计人数（=该分数的最低位次）',
  rank_range           VARCHAR(32)  DEFAULT NULL            COMMENT '排名区间（如"11-11"）',
  historical_score     VARCHAR(255) DEFAULT NULL            COMMENT '历史同位次考生得分（跨年同位分换算原始数据）',
  province             VARCHAR(16)  NOT NULL                COMMENT '省份',
  PRIMARY KEY (id),
  KEY idx_prov_year_cat (province, exam_year, category),
  KEY idx_score_value   (score_value),
  KEY idx_batch         (batch)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='一分一段/批次控制线';

-- =====================================================================
-- 查询筛选器预聚合表（专业查询/录取检索下拉选项，数据导入后运行
-- scripts/refresh_filter_options.py 刷新）
-- =====================================================================
CREATE TABLE IF NOT EXISTS major_filter_options (
  province   VARCHAR(16) NOT NULL,
  exam_year  SMALLINT UNSIGNED NOT NULL,
  dim        VARCHAR(16) NOT NULL,
  value      VARCHAR(255) NOT NULL,
  cnt        INT UNSIGNED NOT NULL,
  PRIMARY KEY (province, exam_year, dim, value),
  KEY idx_dim_scope (dim, province, exam_year)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='专业查询筛选器预聚合选项';

CREATE TABLE IF NOT EXISTS score_filter_options (
  province   VARCHAR(16) NOT NULL,
  exam_year  SMALLINT UNSIGNED NOT NULL,
  dim        VARCHAR(16) NOT NULL,
  value      VARCHAR(255) NOT NULL,
  cnt        INT UNSIGNED NOT NULL,
  PRIMARY KEY (province, exam_year, dim, value),
  KEY idx_dim_scope (dim, province, exam_year)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='录取检索筛选器预聚合选项';

CREATE TABLE IF NOT EXISTS dataset_coverage (
  province VARCHAR(16) NOT NULL,
  exam_year SMALLINT UNSIGNED NOT NULL,
  category VARCHAR(32) NOT NULL,
  dataset VARCHAR(24) NOT NULL COMMENT 'plan, major_score, school_score, ranking',
  status VARCHAR(16) NOT NULL COMMENT 'COMPLETE, PARTIAL 或 UNKNOWN',
  source_note VARCHAR(255) DEFAULT NULL,
  updated_at DATETIME DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (province, exam_year, category, dataset)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='按数据来源区分覆盖范围';

CREATE TABLE IF NOT EXISTS admission_mapping (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  province VARCHAR(16) NOT NULL,
  category VARCHAR(32) NOT NULL,
  target_year SMALLINT UNSIGNED NOT NULL,
  history_year SMALLINT UNSIGNED NOT NULL,
  target_school VARCHAR(128) NOT NULL,
  target_major VARCHAR(128) NOT NULL,
  target_batch VARCHAR(32) NOT NULL,
  target_group VARCHAR(32) NOT NULL DEFAULT '',
  history_school VARCHAR(128) NOT NULL,
  history_major VARCHAR(128) NOT NULL,
  history_batch VARCHAR(32) NOT NULL,
  history_group VARCHAR(32) NOT NULL DEFAULT '',
  project VARCHAR(64) NOT NULL,
  source_note VARCHAR(512) NOT NULL,
  verified TINYINT NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_mapping (province, category, target_year, history_year,
                         target_school, target_major, target_batch, target_group, project),
  CHECK (history_year < target_year AND verified IN (0,1) AND CHAR_LENGTH(TRIM(source_note)) > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='人工核验的跨年招生项目，组号不带括号';

CREATE TABLE IF NOT EXISTS data_import_log (
  id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  dataset VARCHAR(24) NOT NULL,
  source_url VARCHAR(1024) NOT NULL,
  source_sha256 CHAR(64) NOT NULL,
  row_count INT UNSIGNED NOT NULL,
  data_version VARCHAR(64) NOT NULL,
  note VARCHAR(512) NOT NULL,
  imported_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_source (dataset,source_sha256)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='与导入事务一起提交的原件摘要和校验数量';

CREATE TABLE IF NOT EXISTS admission_rank_estimate (
  dataset VARCHAR(24) NOT NULL,
  score_id BIGINT UNSIGNED NOT NULL,
  score_value SMALLINT UNSIGNED NOT NULL,
  first_rank INT UNSIGNED NOT NULL,
  last_rank INT UNSIGNED NOT NULL,
  PRIMARY KEY (dataset, score_id),
  CHECK (first_rank > 0 AND first_rank <= last_rank)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='一分一段推算同分区间，独立于公布位次';

CREATE TABLE IF NOT EXISTS official_control_line (
  province VARCHAR(16) NOT NULL,
  exam_year SMALLINT UNSIGNED NOT NULL,
  category VARCHAR(32) NOT NULL,
  batch VARCHAR(32) NOT NULL,
  plan_type VARCHAR(32) NOT NULL,
  control_line SMALLINT UNSIGNED NOT NULL,
  source_url VARCHAR(512) NOT NULL,
  PRIMARY KEY (province,exam_year,category,batch,plan_type)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='有招生类型限定的官方控制线，仅供对应类别查询';
