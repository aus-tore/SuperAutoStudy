# SuperAutoStudy · 个人优化版

[![Release](https://img.shields.io/github/v/release/aus-tore/SuperAutoStudy?style=flat-square)](https://github.com/aus-tore/SuperAutoStudy/releases)
[![Stars](https://img.shields.io/github/stars/aus-tore/SuperAutoStudy?style=social)](https://github.com/aus-tore/SuperAutoStudy)
[![Issues](https://img.shields.io/github/issues/aus-tore/SuperAutoStudy?color=blue)](https://github.com/aus-tore/SuperAutoStudy/issues)
[![License](https://img.shields.io/github/license/aus-tore/SuperAutoStudy?color=orange)](LICENSE)

> 基于开源项目 [DuanInnovator/SuperAutoStudy](https://github.com/DuanInnovator/SuperAutoStudy) 的二次开发版本：
> 保留超星协议层，重做网页控制台，补齐任务点类型与稳定性，并做成 **Windows 一键安装包（内置 JRE 与 MySQL）**。

---

## ⚠️ 使用边界与免责声明（必读）

- 本程序仅供**个人学习与技术探讨**使用，禁止用于商业用途、代刷服务或任何违反所在院校规定的行为。
- 使用者应自行确认并遵守所在学校/机构的规定与当地法律法规；因使用本程序产生的一切后果（账号处罚、成绩异常、纠纷等）**由使用者自行承担，与作者无关**。
- 本仓库与安装包**不包含任何人的 API Key、账号密码或题库数据**，相关配置由使用者自行填写。
- 电脑端刷课时请勿用手机同时刷同一门课，同一账号多设备同时播放容易被系统判定为异常。
- **风险提示**：挂机刷课在单一账号下本身没有额外风险；但若**同一时间、同一 IP 下多个账号同时刷课**，学习通后台可能出现日志报错或风控记录，由此导致的账号异常、成绩异常、账号处罚等后果由使用者自行负责。
- 如需在学校、机构或其他业务场景中使用，请先自行厘清授权、合规与责任边界。

---

## 📌 这个版本做了什么

在原项目基础上，主要改动集中在「能装、能用、能刷全」三件事：

| 能力 | 原项目 | 本仓库 |
| --- | --- | --- |
| 部署方式 | Docker Compose + 中间件（Dubbo / RabbitMQ / Redis / Nacos） | **Windows 安装包**：内置 JRE 17 与 MySQL 8，双击安装即可 |
| 使用界面 | 主要靠接口调用 | **内置 Web 控制台**：任务管理、实时日志、一键作答、环境自检、智能诊断 |
| 任务点类型 | 视频 / 文档 / 章节测验 | 视频 / 音频 / 文档 / 阅读 / **图书** / 章节测验 |
| 多页知识卡片 | 只请求 `num=0..2` 三页 | **自动翻页直到无卡片**（修复第 4 页起任务点永远刷不到） |
| 已完成章节 | 逐个任务点重刷 | 解析课程大纲，**跳过已完成小节**，只补未完成 |
| 结束校验 | 无 | 刷完自动复核任务点，缺的再补一轮 |
| 退不出 / 掉线 | 需手动杀进程 | **一键关闭**（关闭前自检）+ **重启后端** + 隐藏守护进程 |
| 密钥存储 | 明文配置文件 | **Windows DPAPI 加密**，仅当前 Windows 用户可解密 |

---

## ⬇️ 下载与安装

**系统要求**：Windows 10 / 11 x64，磁盘预留约 1 GB，无需预装 Java / MySQL / 任何运行库。

1. 打开 [Releases](https://github.com/aus-tore/SuperAutoStudy/releases/latest)，下载 `SuperAutoStudy-Setup-x.x.x.exe`；
2. 双击安装，阅读安装声明后一路下一步（默认安装到 `D:\SuperAutoStudy`，可改盘）；
3. 安装完成后自动执行**环境自检**（初始化随包 MySQL、建库建表、启动后端并做健康检查），报告见 `安装目录\logs\selfcheck.txt`；
4. 双击桌面「SuperAutoStudy 控制台」→ 静默启动，浏览器自动打开 `http://localhost:3030`。

卸载：开始菜单 →「卸载 SuperAutoStudy」，或设置 → 应用；卸载前会自动停止后端与随包 MySQL。

---

## 🚀 使用方法（从安装到刷课）

1. **接入模型（唯一需要手动填的配置）**
   首次打开控制台会自动弹出「AI 接入」窗口（不填也能用，但章节测验只能走本地题库与默认答案）。
   - Base URL 默认 `https://ark.cn-beijing.volces.com/api/v3`（火山方舟 OpenAI 兼容接口，任何兼容接口都可填）
   - Model 填你的推理接入点 / 模型名
   - API Key 填自己的 Key，保存后点「测试连接」
   - Key 使用 Windows DPAPI 加密保存在 `安装目录\data\ai.dat`，不会上传、不会进安装包
2. **登录学习通账号**：在控制台填写账号密码 → 登录（返回的 Cookie 会就近保存到本地数据库）
3. **拉取课程**：选择账号刷新课程列表 → 勾选要刷的课程
4. **开始刷课**：创建任务后程序按小节顺序处理任务点，右侧「实时日志」可看到当前任务点、进度与异常
5. **一键作答**：对已完成的章节测验，按「本地题库 → AI → 默认答案」的顺序自动作答
6. **收尾**：顶栏「一键关闭」→ 弹窗自检任务完成情况 → 确认后停止刷课、关闭后端与随包 MySQL

---

## 🧠 工作原理

```text
登录(passport2/AES) → 课程列表 → 课程大纲(章节/小节/完成状态)
        │
        └─ 逐个小节：GET /mooc-ans/knowledge/cards?num=0..20   ← 关键：多页卡片
                 │
                 ├─ attachments[].type = video  → /mooc-ans/multimedia/log/a/{cpi}  心跳上报进度
                 ├─ attachments[].type = audio  → 同上（Audio 分支，规避 403 code=6）
                 ├─ attachments[].type = document → /ananas/job/document
                 ├─ attachments[].type = read     → /ananas/job/readv2
                 ├─ property.module = insertbook  → /mooc-ans/job/book     ← 图书任务点
                 └─ attachments[].type = workid   → 抓题 → 本地题库/AI → 提交
```

几个容易踩坑的点，本仓库都已处理：

- **一个知识点会被拆成多页卡片**（`num=0,1,2,3…`）。只取前 3 页会漏掉后面的视频，表现为“这个章节 0/10 永远刷不满”。现在会一直翻页到没有 `attachments` 为止，并按 `jobid` 去重。
- **图书任务点（insertbook）** 的 `type` 是空的，老的解析会当成“未支持类型”跳过。现在按 `property.module` 识别，调用 `/mooc-ans/job/book` 完成（等价于点进图书再返回）。
- **已通过的任务** 卡片带 `isPassed:true`，直接跳过；小节已完成则整节跳过，避免把已完成的内容从头滚一遍。
- **音频任务** 用 Audio 类型上报，避免学习通返回 `403 code=6` 被误判为失败。

### 守护进程

安装目录下的 `watchdog.ps1` 由快捷方式静默启动：

- 每 4 秒检查随包 MySQL 与后端端口，掉线自动拉起；
- 在本机 `127.0.0.1:3031` 暴露一个极小的控制接口，供控制台调用：
  - `GET /ping`、`GET /status`
  - `GET /restart`：重启后端（对应页面「重启后端」按钮）
  - `GET /exit`：停止后端与 MySQL 并退出守护（对应「一键关闭」）
- 日志：`安装目录\logs\watchdog.log`

---

## ⚙️ 配置说明

| 位置 | 内容 | 是否随安装包生成 |
| --- | --- | --- |
| `安装目录\data\ai.dat` | AI 接口配置，`api-key` 为 DPAPI 密文 | 首次保存时生成 |
| `安装目录\app\config\application-dev.yml` | 数据库地址/账号/密码、服务端口 3030、日志路径 | 安装时自动生成 |
| `安装目录\config\application-dev.yml` | 上面这份的副本（工作目录兜底加载） | 安装时自动生成 |
| `安装目录\db-port.txt` | 随包 MySQL 实际端口 | 安装时自动生成 |
| `安装目录\mysql\my.ini` | 随包 MySQL 配置（端口、数据目录、字符集） | 安装时自动生成 |
| `安装目录\logs\` | `superauto.log`、`install.log`、`selfcheck.txt`、`watchdog.log` | 运行时生成 |

端口占用规则：

- 后端固定 `3030`；
- 随包 MySQL 在 `3306-3310` 中自动挑一个空闲端口（已装 MySQL 的机器不受影响）；
- 守护进程 `3031`（仅本机回环）。

环境变量（由启动脚本注入，无需手动设置）：`SAS_CONFIG_DIR=安装目录\data`、`SPRING_CONFIG_ADDITIONAL_LOCATION=file:安装目录/app/config/`。

---

## 🧩 控制台接口（便于二次开发）

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/chaoxing` | 启动待处理任务 |
| POST | `/chaoxing/course` | 拉取账号课程列表 |
| GET | `/chaoxing/course/outline` | 课程大纲与完成度 |
| GET | `/chaoxing/dashboard/tasks` | 任务列表 |
| GET | `/chaoxing/dashboard/logs` | 任务日志 |
| GET | `/chaoxing/dashboard/health` | 健康检查 |
| POST | `/chaoxing/dashboard/tasks/{id}/restart` | 重试任务 |
| POST | `/chaoxing/dashboard/answer/course` | 一键作答（按课程） |
| POST | `/chaoxing/dashboard/answer/account` | 一键作答（按账号） |
| GET/POST/DELETE | `/chaoxing/dashboard/ai/config` | 读取 / 保存 / 清除 AI 配置 |
| GET | `/chaoxing/dashboard/selfcheck` | 关闭前自检统计 |
| POST | `/chaoxing/dashboard/backend/restart` | 后端自重启（守护进程会拉起） |
| POST | `/chaoxing/dashboard/shutdown` | 停止刷课并退出后端 |

---

## 🛠️ 本地开发与打包

环境：JDK 17、Maven 3.9、Inno Setup 6（Windows）。

```bash
mvn -DskipTests package
# 产物：target/SuperAuto-1.0-SNAPSHOT.jar
# 复制到 dist\image\SuperAutoStudy\app\ 后，用 ISCC 编译 installer\app.iss 生成安装包
```

> ⚠️ 仓库出于安全考虑忽略了 `src/main/resources/application-dev.yml`、`application-prod.yml`、`bootstrap.yml`、`super-star.yml`。
> 从零 clone 构建时请自行补上（可参考 jar 内同名文件的结构），或直接使用 Releases 里的安装包。

目录结构（主要部分）：

```text
src/main/java/com/tihai/
  controller/        控制台与课程接口
  service/superstar/ 登录、任务调度、AI 配置
  utils/CourseUtil   任务点抓取与各类任务上报（视频/文档/图书/测验）
  utils/Decode       课程、章节、任务卡片解析
installer/
  app.iss            Inno Setup 安装脚本（声明页、自检、快捷方式、卸载）
  watchdog.ps1       隐藏守护进程
  launch.vbs         静默启动（无黑窗 + 自动开浏览器）
  deploy/            安装期初始化脚本与建表 SQL
web/index.html       控制台单页（构建时打入 jar 的 static/）
web/docs/            应用内文档（安装/架构/数据模型/约定）
```

---

## ❓常见问题

- **某个章节一直 0/N 刷不满**：多为多页卡片或图书任务点，本版本已修复，请使用 `v1.0.0` 及以后版本。
- **AI 显示未配置 / 换了电脑 Key 失效**：DPAPI 密文绑定 Windows 用户，换用户或换机器后需要在「AI 接入」重新填写。
- **3030 端口被占用**：先结束旧的 `SuperAutoStudy.exe` 进程再启动；守护日志会记录拉起失败原因。
- **关闭后又自动启动**：请用控制台「一键关闭」（会通知守护进程一起退出），不要只关浏览器标签页。
- **安装自检失败**：查看 `安装目录\logs\selfcheck.txt`，再对照 `install.log`、`superauto.log` 定位。

---

## 📚 更多文档

- [安装与部署](web/docs/INSTALL.md) · [架构说明](web/docs/ARCHITECTURE.md) · [数据模型](web/docs/DATA_MODEL.md) · [开发约定](web/docs/CONVENTIONS.md) · [AI 接入](web/docs/API.md)
- 控制台右上角「使用文档」可直接在应用内查看以上内容。

## 🙏 致谢

- 上游项目：[DuanInnovator/SuperAutoStudy](https://github.com/DuanInnovator/SuperAutoStudy)
- 许可：沿用上游 LICENSE，详见 [LICENSE](LICENSE)
