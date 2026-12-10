# 数据表结构

数据库名 `tihai`，字符集 utf8mb4 / utf8，引擎 InnoDB。建表脚本在仓库 `sql` 目录。

## th_wk_queue（任务队列）

- `id`：任务 ID（字符串，varchar 20）。
- `login_account`：学习通账号。
- `password`：密码（控制台接口返回时会置空）。
- `course_id` / `course_name`：课程 ID 与名称。
- `priority`：优先级，数字越小越先执行。
- `status`：0 待处理 / 1 进行中 / 2 队列中 / 3 考试中 / 4 已完成 / 5 异常 / 6 暂停。
- `retry_count`：重试次数。
- `creat_time`：创建时间（字段名就是 creat_time）。
- `machine_num`：执行机器编号。

## th_wk_log（学习进度日志）

- `id`：自增主键。
- `login_account` / `course_name`：账号与课程。
- `current_chapter_index`：当前章节序号（从 0 开始，断点续学依赖它）。
- `current_job_id` / `current_job`：当前任务点 ID 与名称。
- `current_progress`：当前章节进度百分比。
- `status`：与队列表一致的状态码。
- `error_message`：异常原因。
- `verify_status` / `verify_message`：任务点校验状态与说明（通过 / 补刷中 / 异常）。
- `start_time` / `end_time`：开始与更新时间。
- `machine_num`：执行机器编号。

## th_wk_user（账号信息）

- `account` / `password`：账号与密码。
- `school_name` / `name` / `fid`：学校、姓名、学校 ID。
- `cookies`：登录态 Cookie 文本，复用登录时使用。

## th_wk_work（章节测验收集）

- `id`：自增主键。
- `login_account` / `course_name` / `course_id` / `clazz_id` / `cpi`：课程定位信息。
- `knowledge_id` / `job_id` / `work_id` / `enc` / `ktoken`：测验提交所需参数。
- `chapter_index` / `section_title`：章节序号与小节标题。
- `question_count` / `answered_count`：题目数与已作答数。
- `status`：0 待作答 / 1 已作答待提交 / 2 已提交 / 3 失败。
- `error_message`：失败原因。
- `form_json`：提交表单原始字段（不含题目列表）。
- `create_time` / `update_time`：创建与更新时间。
- 唯一键：`login_account + course_name + job_id`，避免重复收题。

## th_wk_question（测验题目）

- `id`：自增主键。
- `work_id`：所属作业 ID。
- `qid` / `q_type` / `title` / `options`：题目 ID、题型、题干、选项（换行分隔）。
- `answer`：答案。
- `answer_source`：0 未答 / 1 题库 / 2 AI / 3 默认。
- `stem_hash`：题干归一化哈希，用于去重与题库匹配。
- `seq`：题目序号。
- `create_time` / `update_time`：时间字段。

## th_wk_question_bank（本地题库）

- `id`：自增主键。
- `stem_hash`：题干归一化哈希（唯一键）。
- `q_type` / `title` / `options`：题型、题干、选项。
- `answer`：答案，多个答案用 `|` 分隔，作答时随机取一个。
- `hit_count`：命中次数。
- `source`：来源（ai / manual / import）。
- `update_time`：更新时间。

> 题库属于使用者本机数据，安装包与仓库都不包含任何题库内容；导出 / 导入通过控制台题库弹窗完成。
