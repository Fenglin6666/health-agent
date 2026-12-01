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
| **identity**（独立进程 `user-service` :8082） | 回答"你是谁、你的成员是谁、档案是什么" | 认证方式、档案字段、成员策略 |

identity 是**唯一跨进程的模块**。它不知道健康、不知道对话、不知道模型——只认账号、成员、档案。它变的时候，其他模块不该跟着变；其他模块变的时候，它更不该动。

## 依赖方向

```
access ──→ orchestration ──→ capability ──→ kernel
                                 │    │
                                 ↓    ↓
                            knowledge  memory ──→ kernel

safety ←── 被 orchestration / capability 调用，不反向依赖任何模块
evaluation ──→ access（只走 HTTP，不 import 内部类）

access / memory ──→ IdentityPort（跨进程，只走 /internal/auth/introspect）
identity ──→ 无（不依赖任何业务模块）
```

允许：上层调下层。禁止：下层调上层；capability 之间互相调；**identity 反向调任何业务模块**。

`IdentityPort` 是 health-agent 侧唯一的入口，两个 adapter：生产走 HTTP 调 user-service，测试走内存实现。**不启动 user-service 也能跑主服务全部单测。**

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

### identity 的接口（跨进程）

前端调前七个；**health-agent 只调 `introspect` 一个**——这就是整个跨进程依赖的全部。

| 接口 | 输入 → 输出 | 错误 | 幂等 | 可重试 | 顺序依赖 |
|---|---|---|---|---|---|
| `POST /auth/register` | 账号+密码 → accountId, memberId | 409 已存在 / 400 弱密码 | 否 | 否（重试撞 409） | 必须先于登录 |
| `POST /auth/login` | 账号+密码 → token, 成员列表 | 401 统一（不区分账号不存在）/ 423 锁定 | 否（累计失败数） | 否（会加失败计数） | 无 |
| `POST /internal/auth/introspect` | token → accountId, memberId, deleted | 401 无效或过期 | **是** | **是** | 无 |
| `GET /members` | — → 成员列表（含本人） | 401 | 是 | 是 | 无 |
| `POST /members` | 昵称+关系 → id | 400 超上限 / 409 未删成员重名 | 否 | 否（会建重复） | 无 |
| `PATCH /members/{id}` | 昵称/关系 → 成员 | 404 | 是（同 payload） | 是 | 无 |
| `DELETE /members/{id}` | — → `{softDeleted:true}` | 400 本人不可删 / 404 | 是（重复删返回已删） | 是 | 无 |
| `GET /members/{id}/profile` | — → 六字段（`null` / `[]` 分得开） | 404 | 是 | 是 | 无 |
| `PUT /members/{id}/profile` | 六字段 + `confirm` → 档案 | 400 越界 / 428 需二次确认 / 404 | 是（整量替换） | 是 | 无 |

`introspect` 每轮对话调一次，**不加缓存**：加缓存就等于把"撤销即时"打折，而撤销即时正是选 B 的理由。真需要降延迟时，重开条件写在 `stack.md` 里。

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
| **新增** | 无 | 独立进程 `user-service`（`identity` 模块，:8082，独立 schema） | 身份是横切能力，商品/订单服务将来都要调它；塞进主服务等于让它复制三份 |
| **新增** | 无 | `access/IdentityPort`（health-agent 侧唯一入口） | 生产走 HTTP，测试走内存——不启 user-service 也能跑全部单测 |

## identity 的三条自检

| 检查 | 结论 |
|---|---|
| 独立理解 | 能：只认账号、成员、档案；不知道健康内容、不知道对话、不调模型 |
| 独立测试 | 能：`mvn -pl user-service test`；主服务侧用内存 adapter，两条测试链互不牵连 |
| 独立替换 | 能：换成 Keycloak + 自建 profile 表，只改 1 个 adapter + 1 处配置 |

> 这三条是真勾上的，与下面"待 ④ 回检"的那个清单不是一回事——identity 是新建的，边界现在就成立。

## 两个待定

1. **B-007 / B-008 的拦截点放哪**：放 `safety` 做纯函数校验（输入文本 → 是否越界 + 改写建议），由 `access` 在推送前调用；还是放 `capability` 让每个 agent 自己保证。倾向前者——拦截逻辑只写一遍，四个能力共享。
2. **会话并发策略**：拒绝第二个并发请求（409）/ 排队 / 版本号乐观锁。数据层没有锁，见 I-006。倾向前者：单人使用场景下并发几乎只发生在误触，拒绝比排队便宜。

## 记录

> 过一次 ③ 写一行（一次只有一行，不按模块）：**如果这个边界不成立，系统哪里会错**。

- 2026-12-01 · AI · 如果身份不独立成进程并只经 `introspect` 一个接口暴露，第 4 个服务出现时验签逻辑就要被复制第 4 份——那时候改一次密钥算法 = 四个服务同时发版，而 `identity` 反向依赖任何业务模块都会让这条边界失效
