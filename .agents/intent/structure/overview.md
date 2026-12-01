# 结构总览

## 模块

| 模块 | 一句话职责 | 因为什么而变 |
|---|---|---|
| access | HTTP / SSE 入口、租户解析、会话读写 | 接入协议、租户策略 |
| orchestration | 决定这一轮谁答、答不完怎么接 | 编排策略（多意图、交接、预算） |
| capability | 四个能力各自的话术与工具绑定 | 某个能力的知识范围或回答格式 |
| kernel | 跑一个 agent 的循环：调模型、执行工具、收口 | 循环协议（决策类型、预算语义） |
| safety | 进模型前拦域外、出模型后拦越界 | 合规规则与词表 |
| memory | 抽事实、维护账本与投影、检出矛盾 | 画像字段与抽取口径 |
| knowledge | 药品、指标、科室、指南的检索与数据 | 数据源与索引结构 |
| evaluation | 用固定用例集回归行为 | 质量基线 |

## 依赖方向

```
access ──→ orchestration ──→ capability ──→ kernel
                                 │    │
                                 ↓    ↓
                            knowledge  memory ──→ kernel

safety ←── 被 orchestration / capability 调用，不反向依赖任何模块
evaluation ──→ access（只走 HTTP，不 import 内部类）
```

允许：上层调下层。禁止：下层调上层；capability 之间互相调。

## 接口

| 接口 | 输入 → 输出 | 错误 | 幂等 | 可重试 | 顺序依赖 |
|---|---|---|---|---|---|
| `Kernel.run(cfg, session, budget)` | 配置 + 会话 → KernelResult | 不抛，降级返回 timeout / max_steps | 否 | 是（新预算） | 有（依赖会话历史） |
| `ExecuteAgents.run(target, …)` | 能力名 → KernelResult | 未知 target 抛 IllegalStateException | 否 | 是 | 有 |
| `LlmClient.decide(request)` | 提示 + 消息 → Decision | 网络 / 解析异常 | 是 | 是 | 无 |
| `Tool.execute(args)` | 参数 → ToolResult | 不抛，error 放结果里 | 视工具 | 是 | 无 |
| `SafetyGate.review(text, mode, hit)` | 文本 → verdict | 无（纯函数） | 是 | 是 | 无 |
| `SessionStore.find(id, tenant)` | id → Optional | NotFound | 是 | 是 | 无 |
| `FactLedger.append(…)` | 事实 → void | DB 异常 | **否** | **否**（会重复） | 有（append-only） |
| `KnowledgeClient.search(q, k)` | 查询 → List\<Hit\> | 超时返回空 | 是 | 是 | 无 |

## 边界自检

- [ ] 独立理解：不看别的模块，能说清它做什么
- [ ] 独立测试：不启动其他模块，能测
- [ ] 独立替换：整体换掉，其他模块改动 ≤ 2 处

> 三条待 ④ 落地后回检。现在勾上是自欺——结构还没写出来。

## 与现状的差异

| 动作 | 从 | 到 | 理由 |
|---|---|---|---|
| 移动 | `routing/OffTopicFilter` | `safety/` | 它是域外拦截，不是路由。`routing` 包里**没有任何路由逻辑**——路由在 Manager 提示词和 AgentRuntime 里，这个包名是空的 |
| 移动 | `routing/RoutingStats` | `orchestration/` | 计数器跟编排走 |
| 拆分 | `execute/AgentRuntime` | `orchestration/` | 多意图队列、交接、预算都是编排，不是"能力" |
| 拆分 | `execute/ExecuteAgents` | `capability/` | 注册表 + 提示词绑定是能力 |
| 移动 | 7 个 `*Tool`（散在 integration / knowledge / memory） | `capability/tools/` | 工具随能力的话术变，不随数据源变。现在 `memory/HealthRecordTool` 这种归属，改问诊话术要动 memory 包 |
| 保留 | `kernel` | 不变 | 三条自检都过；换掉它只动 orchestration + capability 两处 |

## 两个待定

1. **B-007 / B-008 的拦截点放哪**：放 `safety` 做纯函数校验（输入文本 → 是否越界 + 改写建议），由 `access` 在推送前调用；还是放 `capability` 让每个 agent 自己保证。倾向前者——拦截逻辑只写一遍，四个能力共享。
2. **会话并发策略**：拒绝第二个并发请求（409）/ 排队 / 版本号乐观锁。数据层没有锁，见 I-006。倾向前者：单人使用场景下并发几乎只发生在误触，拒绝比排队便宜。

## 记录

> 过一次 ③ 写一行（一次只有一行，不按模块）：**如果这个边界不成立，系统哪里会错**。
