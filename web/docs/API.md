# 接口清单

统一响应结构：`{ code, msg, data, requestId, systemTime }`，`code=200` 表示成功，`code=201` 表示业务错误（`msg` 为原因，`subCode` 为细分码）。

## 一、任务与课程

- `POST /chaoxing`：提交刷课任务。JSON 体：`loginAccount`、`password`、`courseId`、`courseName`。写入队列表，状态 0。
- `GET /chaoxing`：启动所有待处理任务（进入线程池）。
- `POST /chaoxing/course`：登录并查询课程。JSON 体：`account`、`password`。返回课程列表（含 courseId / clazzId / cpi / title / teacher）。
- `POST /chaoxing/course/progress`：批量查询课程任务点进度。JSON 体：`account`、`password`、`courses`。
- `GET /chaoxing/course/outline?account=&courseId=`：读取课程大纲与章节进度。

## 二、控制台

- `GET /chaoxing/dashboard/health`：健康检查，返回各状态任务数量。
- `GET /chaoxing/dashboard/tasks`：最近 100 条任务（密码已脱敏）。
- `GET /chaoxing/dashboard/logs`：最近 100 条学习日志。
- `GET /chaoxing/dashboard/overview`：顶部总览统计（任务、收题、作答、题库命中）。
- `POST /chaoxing/dashboard/tasks/{id}/restart`：重置为待处理并重新入队。
- `POST /chaoxing/dashboard/pause?account=&course=`：暂停指定课程（当前任务点结束后退出）。
- `DELETE /chaoxing/dashboard/tasks/{id}`：删除任务（运行中会先暂停）。
- `POST /chaoxing/dashboard/answer/course?account=&course=`：单门课程一键作答。
- `POST /chaoxing/dashboard/answer/account?account=`：账号下全部课程一键作答。
- `GET /chaoxing/dashboard/answer/progress?account=`：作答进度与收题 / 命中 / AI 统计。

## 三、题库

- `GET /chaoxing/dashboard/bank?keyword=&limit=`：题库列表（按更新时间倒序）。
- `POST /chaoxing/dashboard/bank/{id}?answer=`：修改答案，多个答案用 `|` 分隔。
- `DELETE /chaoxing/dashboard/bank/{id}`：删除题库记录。
- `GET /chaoxing/dashboard/bank/export`：导出题库 JSON。
- `POST /chaoxing/dashboard/bank/import`：导入题库 JSON（请求体直接是数组）。

## 四、AI 接入

- `GET /chaoxing/dashboard/ai/config`：读取配置。返回 `configured`、`baseUrl`、`model`、`thinkingType`、`keyMasked`、`hasKey`、`configPath`。
- `POST /chaoxing/dashboard/ai/config`：保存配置。JSON 体：`baseUrl`、`apiKey`、`model`、`thinkingType`；`apiKey` 留空表示沿用已保存的 Key。
- `POST /chaoxing/dashboard/ai/test`：用当前配置发起一次最小 `chat/completions` 请求，返回 `ok`、`httpStatus`、`costMs`、`reply` 或 `message`。
- `DELETE /chaoxing/dashboard/ai/config`：清除已保存的 Key。

配置文件位置：默认 `安装目录/data/ai.dat`（API Key 由 Windows DPAPI 加密）；可用启动参数 `-Dsas.config.dir=目录` 覆盖。

## 五、环境自检

- `GET /chaoxing/dashboard/env`：返回 `appVersion`、`os`、`javaVersion`、`mysqlVersion`、`dbUrl`（脱敏）、`configPath`、`aiConfigured`、`checks`（逐项通过情况）、`allPass`、`failed`。

检查项与最低要求：

- Java 17 及以上。
- MySQL 5.7 及以上且可连接。
- 配置目录可写（用于保存 AI Key）。

## 六、静态资源

- `GET /`：控制台页面。
- `GET /docs/README.md` 等：内置文档，供控制台「文档」弹窗读取。
