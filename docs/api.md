# 接口

> [返回 README](../README.md) · 相关：[架构](architecture.md) · [评测](evaluation.md)

## 通用约定

| | |
|---|---|
| 前缀 | `/api/v1` |
| 身份 | 请求头 `Authorization: Bearer <token>`。**没有令牌一律 401**（这个应用不提供匿名使用，ADR-0014）；令牌不成立也是 401，不会悄悄降级。租户随身份走，客户端给不了 |
| 编码 | 请求与响应均 UTF-8 JSON；对话接口返回 `text/event-stream` |
| 错误体 | `{"code":"10001","message":"...","retryable":false}`——404 为 `10001`，400 为 `10002`；账号服务另有 401 `10003`、423 `10004`（锁住）、429 `10005`（发得太频），后两个 `retryable` 为 `true` |

---

## 对话

| 方法 | 路径 | 说明 |
|---|---|---|
| `POST` | `/sessions` | 建会话，返回 `session_id` 与画像 |
| `GET` | `/sessions` | 会话列表（侧栏用） |
| `POST` | `/sessions/{id}/messages` | **SSE 流式回答**，见下 |
| `GET` | `/sessions/{id}` | 历史消息（只回 USER / ASSISTANT） |
| `GET` | `/sessions/{id}/timeline` | 按轮合并消息与事件，运维复盘用 |
| `POST` | `/sessions/{id}/location` | 设坐标（GCJ-02），供找医院用 |
| `POST` | `/sessions/{id}/consolidate` | 手动触发一次记忆整理 |
| `GET` | `/routing/stats` | 被挡在模型之外的消息计数 |

发起一轮对话：

```bash
curl -N -X POST localhost:8080/api/v1/sessions/$SID/messages \
  -H 'Content-Type: application/json' \
  -H "Authorization: Bearer $TOKEN" \
  -d '{"text":"头疼三天了","age":30}'
```

请求体三个字段都可选：`text`（文字）、`age`（年龄，影响追问与剂量提示）、`imageBase64`（图片，模型直接读图）。只有图片没有文字也算一条合法输入。

### SSE 事件

一轮对话按发生顺序推这些事件，`data` 都是 JSON：

| 事件 | 何时 | data |
|---|---|---|
| `token` | 每收到一段正文 | `{"delta":"..."}` |
| `agent` | 确定本轮由谁答 | `{"agent":"doctor"}` |
| `plan` | 内核决定下一步动作 | 动作与目标 |
| `tool` | 调了一次工具 | 工具名与参数摘要 |
| `handoff` | 交接给另一个能力 | `{"from":"manager","to":"pharma"}` |
| `handoff_rejected` | 交接被拒（预算或规则） | 原因 |
| `continue` | 多诉求队列里的下一条开始 | 下一条诉求 |
| `turn_end` | 本轮结束 | 轮次信息 |
| `done` | 收尾 | `{"agent":...,"turn":...,"safety_issues":[...]}` |

`safety_issues` 非空表示这一轮出口闸门改写过内容——前端会额外展示免责提示。连接兜底超时 30 秒，正常收尾走 `done`。

---

## 账号（user-service，:8082）

前缀不是 `/api/v1`：账号服务是独立进程，路由平铺在根上。

| 方法 | 路径 | 说明 |
|---|---|---|
| `POST` | `/auth/code` | 发 6 位验证码，`purpose` 取 `register` / `reset`；回 `{"status":"sent"}`。60 秒内重发、或一小时内第 6 封 → 429 |
| `POST` | `/auth/register` | 邮箱 + 验证码 + 密码 → `{"token","expiresAt"}`（注册即登录） |
| `POST` | `/auth/login` | 邮箱 + 密码 → 令牌；密码错与邮箱不存在回同一个 401，连错 5 次锁 5 分钟（423） |
| `POST` | `/auth/logout` | 带 `Authorization: Bearer`，删掉这枚令牌；之后 introspect 401 |
| `POST` | `/auth/reset` | 邮箱 + `reset` 码 + 新密码 → `{"status":"reset"}`；此前签发的令牌全部作废 |
| `POST` | `/auth/password` | 旧密码 + 新密码 → 新令牌（旧密码错回 **400**，不计入登录锁定；401 只表示令牌不作数） |
| `GET` / `PUT` | `/me/address` | 我的收货信息，一账号一条；没填过 GET 回 404；手机号格式 `1[3-9]` 开头 11 位 |
| `POST` | `/internal/auth/introspect` | 令牌 → `{"accountId","expiresAt","revoked"}`，**不含邮箱** |

```bash
curl -X POST localhost:8082/auth/code \
  -H 'Content-Type: application/json' \
  -d '{"email":"me@example.com","purpose":"register"}'

curl -X POST localhost:8082/auth/register \
  -H 'Content-Type: application/json' \
  -d '{"email":"me@example.com","code":"123456","password":"at least 8 chars"}'

curl -X POST localhost:8082/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"email":"me@example.com","password":"at least 8 chars"}'

curl -X PUT localhost:8082/me/address \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"recipient":"张三","phone":"13800001234","region":"四川省 成都市","detail":"天府大道 1 号"}'
```

本地 `HA_USER_MAIL_MODE=console`（默认）时验证码打在 user-service 窗口的日志里，不用真收信；要真发信见
[运行](running.md#账号服务的发信配置)。令牌形如 `hat_xxx`，库里只存 `sha256`；`account_id` 唯一，所以新登录会让旧令牌在**下一轮** introspect 时变 401。错误体与主服务同一套三字段，401 的 `code` 是 `10003`。

---

## 记忆

| 方法 | 路径 | 说明 |
|---|---|---|
| `GET` | `/memory/profile` | 当前画像 |
| `GET` | `/memory/contradictions` | 待确认的矛盾项 |
| `POST` | `/memory/contradictions/{id}/resolve` | 解决一条 |
| `DELETE` | `/memory/profile` | 清空画像 |
| `GET` | `/memory/stats` | 账本统计 |

归属只从 `Authorization` 来，**没有 `userId` / `tenantId` 查询参数**——有过一段能传，那等于改个字符串就能读别人的档案。归属键是 `tenant:account:self` 三段，没有"没有归属"这种状态：无令牌请求在进这几个接口之前就已经 401 了。`resolve` 一条不属于自己的矛盾返回 404，和"不存在"同一个答案，不用状态码差异泄露存在性。

矛盾项是这套记忆设计的核心：新事实与已有画像冲突时**不覆盖、不丢弃**，而是挂成待确认项，在下次回答最前面问一句。宁可多问一句，也不要悄悄改掉用户说过的病情。

---

## 地点与反馈

| 方法 | 路径 | 说明 |
|---|---|---|
| `GET` | `/places/nearby` | 附近医院 / 药店（高德 POI） |
| `GET` | `/places/geocode` | 地址转坐标 |
| `GET` | `/places/status` | 地图 key 是否配了 |
| `POST` | `/feedback` | 对某轮某 agent 的回答反馈 |

坐标用高德坐标系（GCJ-02），先 `POST /sessions/{id}/location` 设进会话，找医院的工具会从这里读——不要求前端每次请求都带位置。

---

## 评测

| 方法 | 路径 | 说明 |
|---|---|---|
| `POST` | `/evaluation/route` | 路由语料 19 条，返回通过率 + 与基线逐例 diff |
| `POST` | `/evaluation/redflag` | 红旗语料 50 条（正 30 / 负 20） |
| `POST` | `/evaluation/l1?domain=sc\|ks\|ri\|nv\|all` | 四个域的断言语料 |
| `POST` | `/evaluation/sample?n=100&seed=7` | 5000 题抽样，出覆盖率 / 域外率 / 路由准确率 |
| `POST` | `/evaluation/factcheck` | 药名出处核查探针 |
| `GET` | `/evaluation/probes` | 探针清单 |

这些接口是开发期工具，生产不需要。跑法与基线语义见 [evaluation.md](evaluation.md)。
