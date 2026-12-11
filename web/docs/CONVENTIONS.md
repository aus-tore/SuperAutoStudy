# 开发约定与坑位

> **边界提醒**：本项目仅供个人学习与技术探讨，禁止商用、代刷或用于违反院校规定的场景；组织内使用请自行厘清授权与合规边界，相关后果与作者无关。

## 一、构建与运行

- JDK：17（本机 `C:\Program Files\Microsoft\jdk-17.0.11.9-hotspot`）。
- Maven：`D:\tools\maven\apache-maven-3.9.9\bin\mvn.cmd -B -q -s D:\tools\maven\settings.xml`。
- 编译：`mvn -DskipTests compile`；打包：`mvn -DskipTests package`。
- 启动：`java --add-opens java.base/java.lang=ALL-UNNAMED --add-opens java.base/java.util=ALL-UNNAMED --add-opens java.base/java.lang.invoke=ALL-UNNAMED -jar target/SuperAuto-1.0-SNAPSHOT.jar`。
- 端口：后端 3030；构建后控制台直接从 `http://localhost:3030/` 打开，无需额外静态服务器。

## 二、配置与隐私红线

- 仓库与安装包中绝不出现：真实 API Key、账号密码、题库数据。
- `application-dev.yml` 的 `ai.api-key` 必须留空；真实 Key 由使用者在控制台「AI 接入」填写，保存在安装目录 `data\ai.dat`（DPAPI 加密，源码运行时为运行目录 `data`），不得写入系统盘。
- `application-dev.yml` 已加入 `.gitignore`，提交前确认 `git status` 没有真实配置。
- 数据库账号密码属于安装环境配置，安装时由使用者确认，不写进仓库。

## 三、后端约定

- 统一响应使用 `com.tihai.common.R`：`R.ok()` / `R.error(subCode, msg)`；`put(Object)` 写 `data`，`put(String, Object)` 写顶层字段。
- 任务状态码全项目统一：0 待处理 / 1 进行中 / 2 队列中 / 3 考试中 / 4 已完成 / 5 异常 / 6 暂停。
- 线程池拒绝策略使用 `queue.offer`，不要用会抛异常的 `add`，否则递归调用。
- 任务异常信息要带原因与任务名，避免只写「执行失败」。
- `SuperStarTaskServiceImpl` 中方法参数 `SuperStarLog log` 会遮蔽 Lombok 的 `log` 日志器，异常分支不要写 `log.error`，改为拼进 `setErrorMessage` 或使用 `System.err`。
- 收题与作答只通过 `QuestionAnswerService`，不要另写提交逻辑，避免绕过题库与状态机。
- AI 是否可用统一走 `AiConfigService.configured()`（地址 + Key + 模型齐全）。

## 四、前端约定

- 只维护 `web/index.html` 一个文件，无构建步骤；新增弹窗参考题库弹窗的 DOM 与遮罩点击关闭写法。
- 所有请求走 `api(path, options)`，非 200 业务码会抛错，统一 `toast` 提示。
- 轮询刷新使用 `state.refreshSeq` 只让最后一次响应生效，新增并发请求时保持该模式。
- 文案使用中文；日期统一 `fmtTime` 格式化。
- 新增页面元素时同步补充 `.guide` 操作指南，方便使用者理解。

## 五、已知待优化（行为敏感，修改需回归）

- `CourseUtil.studyVideo` 中固定 `sleep(60000)`，正常应按 `waitTime * 1000`，修改前先在测试课程验证。
- `PriorityTaskWrapper.compareTo` 与 `decreasePriority` 的优先级调整策略需与实际队列表现一起验证。
- Cookie 字符串按 `", "` 分割，若服务端返回格式变化需要调整。
- CORS 配置位于 `CorsConfig` / `WebFluxCorsConfig`，当前 yml 未配置 `cors.allow.origins` 时使用代码默认值。
- 密码目前明文存储于 `th_wk_user` 与 `th_wk_queue`，属于历史设计，改造需同时处理登录复用逻辑。

## 六、常见问题定位顺序

1. 控制台「检测连接」是否绿色，`/chaoxing/dashboard/health` 是否 200。
2. 「智能诊断」先看环境检查（Java / MySQL / 配置目录），再看任务异常与停滞。
3. 「学习进度日志」的错误列给出具体原因（登录失效、任务点结构变化、提交被拒绝等）。
4. 数据库层：确认 MySQL 正在运行、库 `tihai` 存在、表结构已导入。
5. AI 层：先在「AI 接入」点「测试连接」，区分 Key 无效、余额不足（403）、模型 ID 不存在。
