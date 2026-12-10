SET NAMES utf8mb4;

-- ----------------------------
-- 章节测验（作业）收集表：刷课时只收题不交卷
-- ----------------------------
DROP TABLE IF EXISTS `th_wk_question`;
DROP TABLE IF EXISTS `th_wk_work`;
CREATE TABLE `th_wk_work` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT COMMENT 'id',
  `login_account` varchar(255) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '登陆账号',
  `course_name` varchar(255) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '课程名称',
  `course_id` varchar(64) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '课程id',
  `clazz_id` varchar(64) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '班级id',
  `cpi` varchar(64) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'cpi',
  `knowledge_id` varchar(64) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '章节知识点id',
  `job_id` varchar(128) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '任务点jobid',
  `work_id` varchar(128) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '作业id',
  `enc` varchar(128) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'enc',
  `ktoken` varchar(128) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT 'ktoken',
  `chapter_index` int(11) NULL DEFAULT 0 COMMENT '章节序号',
  `section_title` varchar(255) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '小节/测验标题',
  `question_count` int(11) NULL DEFAULT 0 COMMENT '题目数量',
  `answered_count` int(11) NULL DEFAULT 0 COMMENT '已作答数量',
  `status` int(1) NULL DEFAULT 0 COMMENT '0-待作答 1-已作答待提交 2-已提交 3-失败',
  `error_message` varchar(500) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '错误信息',
  `form_json` text CHARACTER SET utf8 COLLATE utf8_general_ci NULL COMMENT '提交表单原始字段(JSON)',
  `create_time` datetime NULL DEFAULT NULL COMMENT '创建时间',
  `update_time` datetime NULL DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE KEY `uk_work` (`login_account`, `course_name`, `job_id`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8 COLLATE = utf8_general_ci COMMENT = '章节测验收集表' ROW_FORMAT = Dynamic;

-- ----------------------------
-- 题目表
-- ----------------------------
CREATE TABLE `th_wk_question` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT COMMENT 'id',
  `work_id` bigint(20) NULL DEFAULT NULL COMMENT '所属作业id',
  `qid` varchar(64) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '题目id',
  `q_type` varchar(32) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '题型 single/multiple/judgement/completion',
  `title` text CHARACTER SET utf8 COLLATE utf8_general_ci NULL COMMENT '题干',
  `options` text CHARACTER SET utf8 COLLATE utf8_general_ci NULL COMMENT '选项(换行分隔)',
  `answer` varchar(500) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '答案',
  `answer_source` int(1) NULL DEFAULT 0 COMMENT '0-未答 1-题库 2-AI 3-默认',
  `stem_hash` varchar(64) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '题干归一化hash',
  `seq` int(11) NULL DEFAULT 0 COMMENT '题目序号',
  `create_time` datetime NULL DEFAULT NULL COMMENT '创建时间',
  `update_time` datetime NULL DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`) USING BTREE,
  KEY `idx_work` (`work_id`) USING BTREE,
  KEY `idx_hash` (`stem_hash`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8 COLLATE = utf8_general_ci COMMENT = '章节测验题目表' ROW_FORMAT = Dynamic;

-- ----------------------------
-- 本地题库表
-- ----------------------------
DROP TABLE IF EXISTS `th_wk_question_bank`;
CREATE TABLE `th_wk_question_bank` (
  `id` bigint(20) NOT NULL AUTO_INCREMENT COMMENT 'id',
  `stem_hash` varchar(64) CHARACTER SET utf8 COLLATE utf8_general_ci NOT NULL COMMENT '题干归一化hash',
  `q_type` varchar(32) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '题型',
  `title` text CHARACTER SET utf8 COLLATE utf8_general_ci NULL COMMENT '题干',
  `options` text CHARACTER SET utf8 COLLATE utf8_general_ci NULL COMMENT '选项',
  `answer` varchar(500) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '答案',
  `hit_count` int(11) NULL DEFAULT 0 COMMENT '命中次数',
  `source` varchar(16) CHARACTER SET utf8 COLLATE utf8_general_ci NULL DEFAULT NULL COMMENT '来源 ai/manual',
  `update_time` datetime NULL DEFAULT NULL COMMENT '更新时间',
  PRIMARY KEY (`id`) USING BTREE,
  UNIQUE KEY `uk_stem_hash` (`stem_hash`) USING BTREE
) ENGINE = InnoDB CHARACTER SET = utf8 COLLATE = utf8_general_ci COMMENT = '本地题库表' ROW_FORMAT = Dynamic;
