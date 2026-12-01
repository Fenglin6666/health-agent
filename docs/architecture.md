# 架构

> [返回 README](../README.md) · 相关：[接口](api.md) · [评测](evaluation.md) · 结构决策原件：[`.agents/intent/structure/`](../.agents/intent/structure/)

## 一、全图

```
                    ┌──────────────┐
  浏览器  ──────────▶│  web :5173   │  Vue 3 + Vite，SSE 流式渲染
                    └──────┬───────┘
                           │ /api 代理
                    ┌──────▼───────────────────────────┐
                    │  health-agent :8080              │
                    │                                  │
                    │  access        会话 / SSE / 租户  │
                    │  orchestration AgentRuntime      │
                    │  capability    manager + 4 能力   │
                    │  kernel        调模型 / 跑工具     │
                    │  safety        域外过滤 / 出口闸门 │
                    │  memory        事实账本 / 画像     │
                    │  knowledge     药品 / 指标 / 科室  │
                    │  evaluation    固定语料回归        │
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

## 二、八个模块各管一件事

| 模块 | 一句话职责 | 因为什么而变 |
|---|---|---|
| `access` | HTTP / SSE 入口、租户解析、会话读写 | 接入协议、租户策略 |
| `orchestration` | 决定这一轮谁答、答不完怎么接 | 编排策略（多意图、交接、预算） |
| `capability` | 四个能力各自的话术与工具绑定 | 某个能力的知识范围或回答格式 |
| `kernel` | 跑一个 agent 的循环：调模型、执行工具、收口 | 循环协议（决策类型、预算语义） |
| `safety` | 进模型前拦域外、出模型后拦越界 | 合规规则与词表 |
| `memory` | 抽事实、维护账本与投影、检出矛盾 | 画像字段与抽取口径 |
| `knowledge` | 药品、指标、科室、指南的检索与数据 | 数据源与索引结构 |
| `evaluation` | 用固定用例集回归行为 | 质量基线 |

**依赖方向**（不许反向）：

```
access ──→ orchestration ──→ capability ──→ kernel
                                 │    │
                                 ↓    ↓
                            knowledge  memory ──→ kernel

safety ←── 被 orchestration / capability 调用，不反向依赖任何模块
evaluation ──→ access（只走 HTTP，不 import 内部类）
```

这条方向被 `ArchitectureTest` 守着一部分。改代码时如果发现"为了让 A 用 B，得让 B 反过来依赖 A"，那不是要加依赖，是**边界切错了**——回 ③。

### 目标结构 ≠ 当前包名

上表是 ③ 定下的目标结构，**代码里还是旧包名，迁移没做完**：

| 目标模块 | 现在在 | 状态 |
|---|---|---|
| `access` | `platform/` | 已对得上 |
| `orchestration` | `execute/`（`AgentRuntime`） | 待改名 + 拆分 |
| `capability` | `execute/`（`ExecuteAgents`）+ 散落的 `*Tool` | 待拆 |
| `kernel` | `kernel/` | 已对得上，自检通过 |
| `safety` | `safety/` + `routing/OffTopicFilter` | 待归并 |
| `memory` | `memory/` | 已对得上 |
| `knowledge` | `knowledge/` | 已对得上 |
| `evaluation` | `evaluation/` | 已对得上 |

逐条差异和理由在 [`.agents/intent/structure/overview.md`](../.agents/intent/structure/overview.md) 的「与现状的差异」表。**看代码时按包名找，看设计时按模块找**，两边暂时对不上是已知的。

## 三、一轮对话怎么走

以「头疼三天了，要吃点什么」为例：

1. **接入**（`access`）——`POST /sessions/{id}/messages`，开 `SseEmitter`（30s 兜底超时），编排放虚拟线程，接口立刻返回
2. **域外过滤**（`safety`）——规则词表命中就直接回固定话术，**不进模型**，只计数（`/routing/stats`）。这是唯一用规则的地方，业务意图全交模型
3. **路由**（`orchestration` → `capability`）——manager agent 判断为问诊还是问药，1 步内出结果，`handoff` 事件告诉前端交接
4. **执行**（`kernel`）——目标 agent 循环：调模型 → 可能调工具（药品检索、附近药店）→ 收口。每个 agent 的步数上限不同（doctor 6 / pharma 4 / report 4 / care 3），整轮上限 10 步、15s
5. **出口闸门**（`safety`）——token **边生成边改写**，不是事后审查：尾巴只要还是某个禁用短语的前缀，就一个字都不发
6. **落账**（`memory`）——本轮结束抽事实进账本；与已有画像冲突的，生成待确认项挂在下次回答最前面
7. **收尾**——`done` 事件带 `agent` / `turn` / `safety_issues`，用户与助手消息各落一条

多诉求时第 3 步会入队：主诉求先答，剩下的在当前 agent 答完后自动交接（`continue` 事件），整轮共用一个步数预算。

## 四、三个值得说明的决策

**为什么把网关拆出来。** 主服务一旦持有密钥，任何一次日志打印、异常堆栈、配置 dump 都可能泄漏，而这三种事在排障时天天发生。网关把凭证关在一个只有转发逻辑的进程里，主服务只知道地址。代价是多一跳网络，网关挂了全挂——这个代价接受得下，因为网关无状态，重启即恢复。

**为什么编排分两级。** 合成一级的话，"多意图队列""交接""预算"会和"调模型、跑工具"长在同一个类里，结果是加一个能力要动核心循环。拆开后：`AgentRuntime` 管交接与预算，`AgentKernel` 管单 agent 的一步。加能力的成本被压到「一份 prompt + 一组工具」。代价是跨两级调试，看日志要顺着 `turn` 串。

**为什么路由没有阈值。** 规则只做域外过滤（词表在 `configs/rules/off_topic.yaml`），业务意图全部交给模型判断。没有阈值，就没有"调阈值来把准确率刷上去"这条歪路——准确率只能靠改 prompt 和加语料提，而这两样都有评测盯着。代价是路由不可解释：判错了只能看评测报告，不能看某个分数卡在哪。

## 五、包结构（当前）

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
flow/                  五阶段开发流程说明书（通用，可复用）
.agents/               项目知识：目标、行为、结构、规则、问题单
```

## 六、还没定的两件事

1. **B-007 / B-008 的拦截点放哪**：放 `safety` 做纯函数校验（输入文本 → 是否越界 + 改写建议），还是放 `capability` 让每个 agent 自己保证。倾向前者——拦截逻辑只写一遍，四个能力共享。
2. **会话并发策略**：拒绝第二个并发请求（409）/ 排队 / 版本号乐观锁。数据层没有锁，见 `I-006`。

两条都还没有定论，写在 [`.agents/intent/structure/overview.md`](../.agents/intent/structure/overview.md) 里，不是待办清单，是**改到这里必须重新讨论**的地方。
