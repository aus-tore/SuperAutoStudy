-- SuperAutoStudy 安装用幂等建表脚本
-- 只创建缺失的表，不删除、不清空任何已有数据
SET NAMES utf8mb4;
SET FOREIGN_KEY_CHECKS = 0;

CREATE TABLE IF NOT EXISTS `th_wk_log` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT 'id',
  `login_account` varchar(255) DEFAULT NULL COMMENT '登陆账号',
  `course_name` varchar(255) DEFAULT NULL COMMENT '课程名称',
  `current_chapter_index` int DEFAULT 0 COMMENT '当前章节id',
  `current_job_id` int DEFAULT 0 COMMENT '当前任务点id',
  `current_job` varchar(255) DEFAULT NULL COMMENT '当前任务点',
  `current_progress` decimal(10,2) DEFAULT NULL COMMENT '实时进度',
  `status` tinyint DEFAULT NULL COMMENT '0-待处理，1-进行中，2-队列中，3-考试中，4-已完成，5-异常，6-暂停',
  `error_message` varchar(255) DEFAULT NULL COMMENT '错误信息',
  `remark` varchar(255) DEFAULT NULL COMMENT '备注信息',
  `verify_status` varchar(32) DEFAULT NULL COMMENT '任务点校验状态',
  `verify_message` varchar(255) DEFAULT NULL COMMENT '任务点校验说明',
  `start_time` datetime DEFAULT NULL COMMENT '开始时间',
  `end_time` datetime DEFAULT NULL COMMENT '结束时间',
  `machine_num` varchar(20) DEFAULT NULL COMMENT '所处机器编号',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='网课进度日志表';

CREATE TABLE IF NOT EXISTS `th_wk_queue` (
  `id` varchar(20) NOT NULL COMMENT '任务id',
  `login_account` varchar(255) DEFAULT NULL COMMENT '登陆账号',
  `password` varchar(255) DEFAULT NULL COMMENT '密码',
  `course_id` varchar(255) DEFAULT NULL COMMENT '课程id',
  `course_name` varchar(255) DEFAULT NULL COMMENT '课程名称',
  `priority` int DEFAULT NULL COMMENT '优先级',
  `status` int DEFAULT NULL COMMENT '0-待处理，1-进行中，2-队列中，3-考试中，4-已完成，5-异常，6-暂停',
  `retry_count` int DEFAULT 0 COMMENT '重试次数',
  `creat_time` datetime DEFAULT NULL COMMENT '创建时间',
  `machine_num` varchar(20) DEFAULT NULL COMMENT '所处机器编号',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='网课任务队列表';

CREATE TABLE IF NOT EXISTS `th_wk_user` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT 'id',
  `account` varchar(255) DEFAULT NULL COMMENT '账号',
  `password` varchar(255) DEFAULT NULL COMMENT '密码',
  `school_name` varchar(255) DEFAULT NULL COMMENT '学校名称',
  `name` varchar(255) DEFAULT NULL COMMENT '姓名',
  `fid` bigint DEFAULT NULL COMMENT '学校id',
  `cookies` text COMMENT '用户当前cookie',
  PRIMARY KEY (`id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='网课-用户信息表';

CREATE TABLE IF NOT EXISTS `th_wk_work` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT 'id',
  `login_account` varchar(255) DEFAULT NULL COMMENT '登陆账号',
  `course_name` varchar(255) DEFAULT NULL COMMENT '课程名称',
  `course_id` varchar(64) DEFAULT NULL COMMENT '课程id',
  `clazz_id` varchar(64) DEFAULT NULL COMMENT '班级id',
  `cpi` varchar(64) DEFAULT NULL COMMENT 'cpi',
  `knowledge_id` varchar(64) DEFAULT NULL COMMENT '章节知识点id',
  `job_id` varchar(128) DEFAULT NULL COMMENT '任务点jobid',
  `work_id` varchar(128) DEFAULT NULL COMMENT '作业id',
  `enc` varchar(128) DEFAULT NULL COMMENT 'enc',
  `ktoken` varchar(128) DEFAULT NULL COMMENT 'ktoken',
  `chapter_index` int DEFAULT 0 COMMENT '章节序号',
  `section_title` varchar(255) DEFAULT NULL COMMENT '小节/测验标题',
  `question_count` int DEFAULT 0 COMMENT '题目数量',
  `answered_count` int DEFAULT 0 COMMENT '已作答数量',
  `status` tinyint DEFAULT 0 COMMENT '0-待作答 1-已作答待提交 2-已提交 3-失败',
  `error_message` varchar(500) DEFAULT NULL COMMENT '错误信息',
  `form_json` text COMMENT '提交表单原始字段(JSON)',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_work` (`login_account`, `course_name`, `job_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='章节测验收集表';

CREATE TABLE IF NOT EXISTS `th_wk_question` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT 'id',
  `work_id` bigint DEFAULT NULL COMMENT '所属作业id',
  `qid` varchar(64) DEFAULT NULL COMMENT '题目id',
  `q_type` varchar(32) DEFAULT NULL COMMENT '题型 single/multiple/judgement/completion',
  `title` text COMMENT '题干',
  `options` text COMMENT '选项(换行分隔)',
  `answer` varchar(500) DEFAULT NULL COMMENT '答案',
  `answer_source` tinyint DEFAULT 0 COMMENT '0-未答 1-题库 2-AI 3-默认',
  `stem_hash` varchar(64) DEFAULT NULL COMMENT '题干归一化hash',
  `seq` int DEFAULT 0 COMMENT '题目序号',
  `create_time` datetime DEFAULT NULL COMMENT '创建时间',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`),
  KEY `idx_work` (`work_id`),
  KEY `idx_hash` (`stem_hash`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='章节测验题目表';

CREATE TABLE IF NOT EXISTS `th_wk_question_bank` (
  `id` bigint NOT NULL AUTO_INCREMENT COMMENT 'id',
  `stem_hash` varchar(64) NOT NULL COMMENT '题干归一化hash',
  `q_type` varchar(32) DEFAULT NULL COMMENT '题型',
  `title` text COMMENT '题干',
  `options` text COMMENT '选项',
  `answer` varchar(500) DEFAULT NULL COMMENT '答案',
  `hit_count` int DEFAULT 0 COMMENT '命中次数',
  `source` varchar(16) DEFAULT NULL COMMENT '来源 ai/manual/import',
  `update_time` datetime DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_stem_hash` (`stem_hash`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COMMENT='本地题库表';

SET FOREIGN_KEY_CHECKS = 1;
