# 架构与流程

## 一、整体结构

- 前端：单文件控制台 `web/index.html`（原生 JS，无构建步骤），每 5 秒轮询后端接口刷新状态。
- 后端：Spring Boot 2.7 + MyBatis-Plus + MySQL，入口 `com.tihai.SuperAutoApplication`，端口 3030。
- 数据库：本机 MySQL，库名 `tihai`，表以 `th_wk_` 开头。
- 线程模型：固定大小的优先级线程池（`ThreadPoolExecutor` + `PriorityTaskWrapper`），按课程维度串行推进，暂停通过 `RunningTaskRegistry` 协作式退出。

## 二、后端分层

- `controller`：HTTP 接口。`SuperStarController` 负责任务提交与启动，`SuperStarCourseController` 负责课程查询与大纲，`SuperStarDashboardController` 负责任务 / 日志 / 健康检查 / 作答，`SuperStarExtendController` 负责总览统计、题库管理、任务暂停与删除，`SuperStarEnvController` 负责环境自检，`AiConfigController` 负责 AI 配置读写。
- `service.superstar`：业务实现。`SuperStarLoginServiceImpl` 登录与 Cookie 获取，`SuperStarCookieServiceImpl` Cookie 复用与校验，`SuperStarTaskServiceImpl` 任务入队与线程池调度，`QuestionAnswerService` 收题 / 题库命中 / AI 作答 / 提交，`AiConfigService` AI 配置持久化与连通性测试。
- `utils`：`CourseUtil` 负责具体任务点（视频 / 文档 / 音频 / 测验）的处理，`FontDecoder` 处理学习通字体反爬，`Decode` 处理参数解密，`AnswerUtil` 负责题干归一化哈希。
- `properties`：`AiProperties`、`StudyProperties`、`ThreadPoolProperties` 等配置映射。
- `domain` / `mapper`：表实体与 MyBatis-Plus Mapper。

## 三、主流程

1. 提交任务：前端 `POST /chaoxing` 写入 `th_wk_queue`，状态 0（待处理）。
2. 启动：`GET /chaoxing` 触发 `startChaoxingTask()`，待处理任务包装为优先级任务进入线程池。
3. 登录：`SuperStarLoginServiceImpl` 登录并写入 `th_wk_user` 的 Cookie；同一账号优先复用已有 Cookie。
4. 拉课程与大纲：`SuperStarCourseController` 读取课程、章节与任务点，写入 `th_wk_log` 的当前章节。
5. 逐任务点推进：`CourseUtil` 识别任务类型。视频按 `study.speed` 倍速上报进度，文档 / 音频按对应接口提交。
6. 收题与作答：遇到章节测验时 `QuestionAnswerService.collectAndAnswer` 执行「收题 → 本地题库 → AI → 默认答案 → 提交」，结果写入 `th_wk_work` 与 `th_wk_question`，AI 产出的答案回写 `th_wk_question_bank`。
7. 断点续学：`th_wk_log.current_chapter_index` 记录当前章节，重启任务从该章节继续。
8. 任务点校验：课程进度到 100% 后复核真实任务点，未拿满会自动补刷缺失小节，结果写入 `verify_status` / `verify_message`。

## 四、状态码

任务与日志共用同一套状态：

- 0 待处理
- 1 进行中
- 2 队列中
- 3 考试中
- 4 已完成
- 5 异常
- 6 暂停

作答作业单独一套状态（`th_wk_work.status`）：0 待作答、1 已作答待提交、2 已提交、3 失败。

## 五、前端结构

- 顶栏：服务地址、连接检测、AI 接入、文档、题库、智能诊断。
- 左列：查询课程 + 待提交清单。
- 右列：任务列表（暂停 / 继续 / 重启 / 删除）与学习进度日志（账号分组、章节大纲、任务点校验）。
- 弹窗：AI 接入配置、本地题库管理、智能诊断、环境异常反馈、内置文档。
- 本地状态：`state` 对象保存任务、日志、总览、AI 配置、环境信息；`refreshAll` 只让最后一次请求生效，避免轮询与操作刷新互相覆盖。

## 六、构建时约定

- `web` 目录会在 Maven `process-resources` 阶段复制到 `target/classes/static`，因此 `http://localhost:3030/` 直接就是控制台。
- 控制台的 `fetch("docs/xxx.md")` 相对当前页面，后端运行时可直接读取静态资源中的文档。
- 打包前必须确认 `application-dev.yml` 的 `ai.api-key` 为空，真实 Key 只保存在安装目录 `data`（源码运行为运行目录 `data`），不写入系统盘。
