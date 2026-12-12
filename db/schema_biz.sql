-- =====================================================================
-- 高考志愿辅助填报系统 - 业务表（任务3：用户与角色权限）
-- 依赖：先执行 db/schema.sql 创建 gaokao 库
-- =====================================================================

USE gaokao;

-- ---------------------------------------------------------------------
-- 1. 用户表
--    role: STUDENT=考生 / PARENT=家长 / ADMIN=管理员
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS sys_user;
CREATE TABLE sys_user (
  id              BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  username        VARCHAR(50)  NOT NULL                COMMENT '可修改的展示用户名',
  password_hash   VARCHAR(100) NOT NULL                COMMENT 'BCrypt 密码哈希',
  email           VARCHAR(100) NOT NULL                COMMENT '登录邮箱',
  role            VARCHAR(16)  NOT NULL DEFAULT 'STUDENT' COMMENT '角色',
  status          TINYINT(1)   NOT NULL DEFAULT 1      COMMENT '状态：1正常 0禁用',
  temporary_password_expires_at DATETIME DEFAULT NULL COMMENT '临时口令截止时间，非空需先改密',
  last_login_time DATETIME     DEFAULT NULL            COMMENT '最后登录时间',
  created_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP COMMENT '创建时间',
  updated_at      DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP COMMENT '更新时间',
  PRIMARY KEY (id),
  UNIQUE KEY uk_username (username),
  UNIQUE KEY uk_email (email),
  KEY idx_role  (role)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='用户表';

-- ---------------------------------------------------------------------
-- 2. 考生档案表（考生角色一人一档，家长只读）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS student_profile;
CREATE TABLE student_profile (
  id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  user_id          BIGINT UNSIGNED NOT NULL              COMMENT '关联 sys_user.id',
  real_name        VARCHAR(50)  DEFAULT NULL             COMMENT '姓名',
  province         VARCHAR(16)  DEFAULT NULL             COMMENT '高考省份（与录取数据省份一致）',
  exam_year        SMALLINT UNSIGNED DEFAULT NULL        COMMENT '高考年份',
  category         VARCHAR(32)  DEFAULT NULL             COMMENT '科类（物理类/历史类/综合…）',
  subject_choice   VARCHAR(64)  DEFAULT NULL             COMMENT '选考科目（如"物理+化学+生物"）',
  score            SMALLINT UNSIGNED DEFAULT NULL        COMMENT '高考分数',
  rank_no          INT UNSIGNED DEFAULT NULL             COMMENT '全省位次',
  target_batch     VARCHAR(32)  DEFAULT NULL             COMMENT '目标批次',
  invite_code      VARCHAR(16)  DEFAULT NULL             COMMENT '家长绑定邀请码',
  preferred_provinces VARCHAR(255) DEFAULT NULL          COMMENT '家庭偏好：意向省份（逗号分隔）',
  preferred_majors VARCHAR(255) DEFAULT NULL             COMMENT '家庭偏好：意向专业关键字（逗号分隔）',
  preferred_cities VARCHAR(255) DEFAULT NULL             COMMENT '家庭偏好：意向城市（逗号分隔）',
  max_tuition      INT UNSIGNED DEFAULT NULL             COMMENT '家庭偏好：可接受学费上限(元/年)',
  preference_note  VARCHAR(255) DEFAULT NULL             COMMENT '家庭偏好备注',
  created_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_user (user_id),
  UNIQUE KEY uk_invite_code (invite_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='考生档案';

-- ---------------------------------------------------------------------
-- 3. 家长绑定表（家长凭邀请码绑定考生，绑定后只读）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS parent_binding;
CREATE TABLE parent_binding (
  id               BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  parent_user_id   BIGINT UNSIGNED NOT NULL              COMMENT '家长用户ID',
  student_user_id  BIGINT UNSIGNED NOT NULL              COMMENT '考生用户ID',
  relation         VARCHAR(20)  DEFAULT NULL             COMMENT '关系（父亲/母亲/其他）',
  status           TINYINT(1)   NOT NULL DEFAULT 1       COMMENT '1已绑定 0已解绑',
  created_at       DATETIME     NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  UNIQUE KEY uk_parent_student (parent_user_id, student_user_id),
  KEY idx_student (student_user_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='家长-考生绑定';

-- ---------------------------------------------------------------------
-- 4. 用户服务首次启动时根据 ADMIN_INIT_EMAIL、ADMIN_INIT_PASSWORD 创建管理员。
-- ---------------------------------------------------------------------

-- ---------------------------------------------------------------------
-- 5. 志愿方案表（模块6/7/9）
--    考生/家长均可创建草稿方案；只有考生可确认提交（status=CONFIRMED）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS volunteer_plan;
CREATE TABLE volunteer_plan (
  id         BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  user_id    BIGINT UNSIGNED NOT NULL              COMMENT '所属用户（考生/家长）',
  name       VARCHAR(64)  NOT NULL                 COMMENT '方案名称',
  province   VARCHAR(16)  DEFAULT NULL             COMMENT '高考省份',
  exam_year  SMALLINT UNSIGNED DEFAULT NULL        COMMENT '高考年份',
  category   VARCHAR(32)  DEFAULT NULL             COMMENT '科类',
  score      SMALLINT UNSIGNED DEFAULT NULL        COMMENT '考生分数',
  rank_no    INT UNSIGNED DEFAULT NULL             COMMENT '考生位次',
  status     VARCHAR(16)  NOT NULL DEFAULT 'DRAFT' COMMENT 'DRAFT草稿 / CONFIRMED已确认(仅考生)',
  remark     VARCHAR(255) DEFAULT NULL             COMMENT '备注',
  subject_choice VARCHAR(64) DEFAULT NULL,
  student_user_id BIGINT UNSIGNED DEFAULT NULL COMMENT '家长创建草稿时选择的考生',
  model_version VARCHAR(128) DEFAULT NULL,
  data_version VARCHAR(128) DEFAULT NULL,
  evaluated_at DATETIME DEFAULT NULL,
  share_code VARCHAR(16)  DEFAULT NULL             COMMENT '只读分享码（为空表示未分享）',
  share_created_at DATETIME DEFAULT NULL           COMMENT '分享码生成时间',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_user (user_id),
  UNIQUE KEY uk_share_code (share_code)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='志愿方案';

-- ---------------------------------------------------------------------
-- 6. 志愿项表（模块6/7/9）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS volunteer_item;
CREATE TABLE volunteer_item (
  id                  BIGINT UNSIGNED NOT NULL AUTO_INCREMENT COMMENT '主键',
  plan_id             BIGINT UNSIGNED NOT NULL              COMMENT '方案ID',
  sort_order          INT UNSIGNED NOT NULL DEFAULT 0       COMMENT '志愿顺序（从1开始）',
  school_name         VARCHAR(128) NOT NULL                 COMMENT '院校名称',
  school_code         VARCHAR(16)  DEFAULT NULL             COMMENT '院校代码',
  major_name          VARCHAR(128) DEFAULT NULL             COMMENT '专业名称',
  major_group         VARCHAR(32)  DEFAULT NULL             COMMENT '专业组',
  batch               VARCHAR(32)  DEFAULT NULL             COMMENT '批次',
  subject_requirement VARCHAR(64)  DEFAULT NULL             COMMENT '选科要求',
  major_code          VARCHAR(32) DEFAULT NULL,
  enroll_type         VARCHAR(64) DEFAULT NULL,
  major_note          TEXT,
  eligibility         VARCHAR(16) DEFAULT NULL,
  eligibility_note    VARCHAR(255) DEFAULT NULL,
  reference_only      TINYINT(1) DEFAULT NULL,
  history_scope       VARCHAR(64) DEFAULT NULL,
  evaluation_reason   VARCHAR(255) DEFAULT NULL,
  probability         DECIMAL(5,4) DEFAULT NULL             COMMENT '最近一次评估的录取概率(0~1)',
  bucket              VARCHAR(8)   DEFAULT NULL             COMMENT '冲/稳/保',
  predicted_rank      INT UNSIGNED DEFAULT NULL             COMMENT '预测录取门槛位次',
  remark              VARCHAR(255) DEFAULT NULL             COMMENT '备注',
  created_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
  updated_at DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (id),
  KEY idx_plan (plan_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='志愿项';

-- ---------------------------------------------------------------------
-- 7. 系统参数配置表（模块10 管理后台）
-- ---------------------------------------------------------------------
DROP TABLE IF EXISTS sys_config;
CREATE TABLE sys_config (
  config_key   VARCHAR(64)  NOT NULL COMMENT '配置项',
  config_value VARCHAR(255) NOT NULL COMMENT '配置值',
  description  VARCHAR(255) DEFAULT NULL COMMENT '说明',
  updated_at   DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (config_key)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='系统参数配置';

INSERT INTO sys_config (config_key, config_value, description) VALUES
  ('probability.weight.rank', '0.6', '位次法在综合概率中的权重'),
  ('probability.weight.line', '0.4', '线差法在综合概率中的权重'),
  ('probability.threshold.bao', '0.70', '冲稳保分档：保底概率阈值'),
  ('probability.threshold.wen', '0.35', '冲稳保分档：稳妥概率阈值'),
  ('recommend.limit.per.layer', '6', '智能推荐每档默认返回数量'),
  ('recommend.cache.ttl.seconds', '300', '推荐候选池缓存时间（秒）'),
  ('model.aggregate.strategy', 'EASIEST', '院校专业录取门槛聚合策略：EASIEST/HARDEST/MEDIAN'),
  ('data.version', '', '导入版本，由数据维护脚本管理'),
  ('data.dedup.enabled', 'true', '招生计划数据是否已去重（657万->329万）'),
  ('system.notice', '本系统数据仅供志愿填报参考，请以各省考试院公布为准', '系统公告');
