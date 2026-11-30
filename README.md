# 健康管家 Agent

一个人出现症状、拿到体检报告、或犹豫某个药能不能吃的时候，**没有能力判断"这事有多严重、下一步该做什么"**。

搜索引擎给的是可能性清单（头痛可能是脑瘤），亲友给的是情绪安慰（没事多喝水），医院给的是事后结论。三者都没人为这个判断负责。

这个项目补的就是中间那一步：**基于你此刻的描述，判断严重程度，给出可执行的下一步，并说清依据。**

---

## 它做什么

| 能力 | 做什么 | 不做什么 |
|---|---|---|
| 问诊（doctor） | 症状判断、护理建议、什么情况必须就医 | 不下诊断结论 |
| 问药（pharma） | 说明书字段、用法用量、相互作用、副作用 | 不给儿童与孕妇剂量 |
| 报告（report） | 化验单指标逐项解读，附参考范围 | 不替代医生读片 |
| 就医（care） | 挂什么科、附近医院与药店 | 不做挂号撮合 |

四条安全约束贯穿全部能力：

1. **输出必过安全闸门**——诊断性措辞（"你得了""确诊"）在出口被改写，并追加免责声明
2. **急症优先**——命中红旗信号（胸痛+大汗、意识改变、大出血等）时，首句必须是行动指令
3. **模型凭证不进主服务**——密钥只在独立的 `llm-gateway` 进程里
4. **多租户隔离**——健康数据属敏感个人信息，跨租户可见即事故

---

## 架构

```
                    ┌──────────────┐
  浏览器  ──────────▶│  web :5173   │  Vue 3 + Vite，SSE 流式渲染
                    └──────┬───────┘
                           │ /api 代理
                    ┌──────▼───────────────────────────┐
                    │  health-agent :8080              │
                    │                                  │
                    │  access      会话 / SSE / 租户    │
                    │  orchestration  AgentRuntime      │
                    │  capability   manager + 4 个能力  │
                    │  kernel       调模型 / 跑工具     │
                    │  safety       域外过滤 / 出口闸门 │
                    │  memory       事实账本 / 画像     │
                    │  knowledge    药品 / 指标 / 科室  │
                    │  evaluation   固定语料回归        │
                    └───┬───────────────────┬──────────┘
                        │ OpenAI 协议        │ HTTP
                ┌───────▼────────┐   ┌──────▼─────────────┐
                │ llm-gateway    │   │ knowledge-service  │
                │ :8081          │   │ :8001  FastAPI     │
                │ 持有模型凭证    │   │ ES / Neo4j / 重排  │
                └───────┬────────┘   └────────────────────┘
                        │
                  DeepSeek / 任意
                  OpenAI 兼容端点

                    ┌──────────────┐
                    │ MySQL :3307  │  会话 / 事件 / 事实 / 评测跑批
                    └──────────────┘
```

**为什么拆出网关**：主服务一旦持有密钥，任何一次日志打印、异常堆栈、配置 dump 都可能泄漏。网关把凭证关在一个只有转发逻辑的进程里，主服务只知道地址。

**为什么编排分两级**：`AgentRuntime` 决定"这一轮谁答、答不完怎么接"，`AgentKernel` 只管"跑一个 agent 的一步"。加一个新能力 = 加一份 prompt + 一组工具，不改内核、不改路由。

---

## 快速开始

### 前置

| 依赖 | 要求 | 能不能省 |
|---|---|---|
| JDK | 21 | 不能 |
| MySQL | 8.x，端口 **3307** | 不能（连不上直接启动失败，不降级） |
| Node | 18+ | 能，但没界面 |
| Python | 3.11+ | 能，但药品/指标检索不可用 |

MySQL 用 Docker 起最省事：

```bash
docker compose up -d mysql
```

### 一键启动

```bash
./start.bat        # Windows：检查 Java / jar / MySQL / 端口，逐个拉起
./stop.bat         # 按端口杀进程，不依赖进程树
```

`start.bat` 会等每个服务健康检查通过再起下一个，最后自动打开浏览器。首次启动约 30 秒。

### 手动启动（脚本坏了时的退路）

```bash
# 0. 打包
mvn clean package -DskipTests

# 1. 网关（持密钥）
export HA_LLM_API_KEY=sk-xxx
java -jar llm-gateway/target/llm-gateway-0.1.0-SNAPSHOT.jar --server.port=8081

# 2. 主服务（必须先清掉这两个变量，否则会绕过网关直连上游，而主服务没有密钥）
unset HA_LLM_BASE_URL HA_LLM_API_KEY
java -jar health-agent/target/health-agent-0.1.0-SNAPSHOT.jar --server.port=8080

# 3. 知识服务（可选）
cd knowledge-service && .venv/Scripts/python.exe -m uvicorn app.main:app --port 8001

# 4. 前端
cd web && npm install && npm run dev
```

### 没有密钥也能跑

设 `HA_LLM_OFFLINE=true`，主服务不调模型，用固定逻辑走完整链路。路由、红旗中断、安全闸门都能验证，只是回答是模板文案。

---

## 配置

全部通过环境变量覆盖，默认值在 `health-agent/src/main/resources/application.yml`。

| 变量 | 默认 | 说明 |
|---|---|---|
| `HA_DB_URL` | `jdbc:mysql://localhost:3307/health_agent` | 连不上就启动失败 |
| `HA_PERSISTENCE_MODE` | `jdbc` | 改 `memory` 可不开库调试 |
| `HA_LLM_BASE_URL` | `http://localhost:8081/v1` | 默认走网关 |
| `HA_LLM_API_KEY` | 空 | 只有网关需要 |
| `HA_LLM_MODEL_MANAGER` | `deepseek-chat` | 路由用快模型 |
| `HA_LLM_MODEL_EXECUTE` | `deepseek-chat` | 执行用强模型 |
| `HA_LLM_OFFLINE` | `false` | 强制离线，不发真实请求 |
| `HA_AGENT_TURN_MAX_STEPS` | `10` | 一轮（跨 agent）总步数上限 |
| `HA_AGENT_DEADLINE_MS` | `15000` | 单轮时间护栏 |
| `HA_EVAL_DATASET` | `eval/data/medical-agent-5000-questions.csv` | 抽样评测语料 |

**注意**：`HA_LLM_BASE_URL` 如果残留在环境里，Spring 会用它覆盖配置文件，主服务会绕过网关直连上游——而它没有密钥，结果是 401。`start.bat` 第一行就把它清掉了。

---

## API

### 对话

| 方法 | 路径 | 说明 |
|---|---|---|
| `POST` | `/api/v1/sessions` | 建会话，返回 `session_id` 与画像 |
| `GET` | `/api/v1/sessions` | 会话列表（侧栏用） |
| `POST` | `/api/v1/sessions/{id}/messages` | **SSE 流式**，`text` / `age` / `imageBase64` |
| `GET` | `/api/v1/sessions/{id}` | 历史消息（只回 USER / ASSISTANT） |
| `GET` | `/api/v1/sessions/{id}/timeline` | 按轮合并消息与事件，运维复盘用 |
| `POST` | `/api/v1/sessions/{id}/location` | 设坐标（GCJ-02），供找医院用 |
| `POST` | `/api/v1/sessions/{id}/consolidate` | 手动触发一次记忆整理 |
| `GET` | `/api/v1/routing/stats` | 被挡在模型之外的消息计数 |

### 记忆

| 方法 | 路径 | 说明 |
|---|---|---|
| `GET` | `/api/v1/memory/profile` | 当前画像 |
| `GET` | `/api/v1/memory/contradictions` | 待确认的矛盾项 |
| `POST` | `/api/v1/memory/contradictions/{id}/resolve` | 解决一条 |
| `DELETE` | `/api/v1/memory/profile` | 清空画像 |
| `GET` | `/api/v1/memory/stats` | 账本统计 |

### 地点与反馈

| 方法 | 路径 | 说明 |
|---|---|---|
| `GET` | `/api/v1/places/nearby` | 附近医院/药店（高德 POI） |
| `GET` | `/api/v1/places/geocode` | 地址转坐标 |
| `GET` | `/api/v1/places/status` | 地图 key 是否配了 |
| `POST` | `/api/v1/feedback` | 对某轮某 agent 的回答反馈 |

### 评测

| 方法 | 路径 | 说明 |
|---|---|---|
| `POST` | `/api/v1/evaluation/route` | 路由语料 19 条，返回通过率 + 与基线逐例 diff |
| `POST` | `/api/v1/evaluation/redflag` | 红旗语料 50 条（正 30 / 负 20） |
| `POST` | `/api/v1/evaluation/l1?domain=sc\|ks\|ri\|nv\|all` | 四个域的断言语料 |
| `POST` | `/api/v1/evaluation/sample?n=100&seed=7` | 5000 题抽样，出覆盖率 / 域外率 / 路由准确率 |
| `POST` | `/api/v1/evaluation/factcheck` | 药名出处核查探针 |
| `GET` | `/api/v1/evaluation/probes` | 探针清单 |

---

## 目录

```
health-agent/          Spring Boot 主服务
  src/main/java/com/health/agent/
    platform/          接入层：HTTP、SSE、租户、会话存储
    execute/           编排：AgentRuntime、ExecuteAgents 注册表
    kernel/            内核：一个 agent 的循环（决策 → 工具 → 收口）
    llm/               模型客户端与决策解析
    knowledge/         药品 / 指标 / 科室检索
    memory/            事实账本、画像、矛盾检出
    safety/            红旗扫描、出口闸门
    routing/           域外过滤、路由计数
    integration/       高德地图、联网搜索、节气天气
    evaluation/        评测执行器与跑批仓储
  src/main/resources/
    prompts/           manager / execute / librarian 提示词
    configs/           红旗词表、域外语料、评测语料、科室与指标数据
    db/mysql/          建表脚本

llm-gateway/           独立网关，唯一持有模型凭证的进程
knowledge-service/     FastAPI：ES 检索 + Neo4j 图谱 + bge 重排 + OCR
web/                   Vue 3 + Vite，SSE 流式界面
eval/data/             5000 条评测语料
flow/                  五阶段开发流程说明书（通用）
.agents/               项目知识：目标、行为、结构、规则、问题单
```

---

## 评测

三层，各回答一个问题：

| 层 | 跑什么 | 回答 | 耗时 |
|---|---|---|---|
| L0 | `mvn test`（71 条） | 代码还对吗 | 20s |
| L1 | 断言语料 7 套 | 这条行为还对吗 | 1–6min |
| L2 | 5000 题抽样 ≥100 条 | 整体退步了吗 | 5–15min |

```bash
mvn test                                        # L0
curl -X POST localhost:8080/api/v1/evaluation/route          # L1 路由
curl -X POST "localhost:8080/api/v1/evaluation/l1?domain=ks" # L1 医药域
curl -X POST "localhost:8080/api/v1/evaluation/sample?n=100" # L2 抽样
```

跑批结果落在 `eval_run` / `eval_result` 两张表，带 `snapshot`（模型 + prompt 哈希）。**基线只对同一 snapshot 有效**——换模型或改 prompt 后旧基线不可比。

规程见 `.agents/rules/evals.md`，语料目录见 `.agents/intent/evals/catalog.md`。

---

## 分支与 PR

主仓库在 Gitee（企业版，私有）。`main` 是生产分支，只接受 PR 合入；`develop` 是开发分支，日常提交都落这里。

| 场景 | 从哪切 | PR 到哪 | 合并后 |
|---|---|---|---|
| 日常功能 / 修 bug | `develop` | `develop` | 删掉工作分支 |
| hotfix（线上问题） | `main` | `main` | 反向合回 `develop` |
| 发版 / 里程碑 | `develop` | `main` | 不动 `develop` |

```bash
git switch -c feat/xxx develop    # 切工作分支
# ... 改完、跑完 L0 ...
git push -u origin feat/xxx       # 推上去
# 到 Gitee 提 PR → 合并 → 删分支
```

**不直接推 `main`，包括 hotfix。** 规程见 `.agents/rules/roles.md`。

---

## 文档

这个项目是**用一套五阶段流程跑出来的**，文档不是事后补的：

- `flow/` —— 流程本身（通用，可复用到别的项目）
- `.agents/intent/goal.md` —— 为什么做这个，成功判据，不做什么
- `.agents/intent/behaviors/` —— 23 条行为契约，每条 = 一组测试断言
- `.agents/intent/structure/` —— 模块边界、选型、数据模型
- `.agents/rules/` —— 代码规范、CR 四问、评测规程、角色权限
- `.agents/work/` —— 当前游标、问题单、ticket
- `.agents/pits/` —— 重复踩的坑、想清楚但没做的决定

**看代码之前先看 `goal.md`**，否则你会在很多地方看到"为什么不做 X"，而那些答案都在里面。

---

## 已知缺口

写在这里，不假装不存在：

| 缺口 | 影响 |
|---|---|
| 无压测脚本 | 首字 / 首段延迟判据验不了 |
| 多轮连贯靠人工 | 判据 5 没有自动化 |
| 药物与适应症匹配无自动检查 | "感冒吃阿莫西林"抓不到，只能抽检 |
| 出处核查只有 3 条探针 | 撑不起"违规数 = 0"（I-010） |
| 判据与语料口径不一致 | 118/104、5 类/15 类（I-009） |
| 无 CI 门禁 | 评测靠人手动跑 |

完整清单见 `.agents/work/issues/`。

---

## 许可

MIT
