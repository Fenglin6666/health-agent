# 接口

> [返回 README](../README.md) · 相关：[架构](architecture.md) · [评测](evaluation.md)

## 通用约定

| | |
|---|---|
| 前缀 | `/api/v1` |
| 租户 | 请求头 `X-Tenant-Id`，缺省落 `default` 租户；只做格式校验（`[a-z0-9_-]{1,32}`），真正的身份认证还没做 |
| 编码 | 请求与响应均 UTF-8 JSON；对话接口返回 `text/event-stream` |
| 错误体 | `{"code":"10001","message":"...","retryable":false}`——404 为 `10001`，400 为 `10002` |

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
  -H 'X-Tenant-Id: default' \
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

## 记忆

| 方法 | 路径 | 说明 |
|---|---|---|
| `GET` | `/memory/profile` | 当前画像 |
| `GET` | `/memory/contradictions` | 待确认的矛盾项 |
| `POST` | `/memory/contradictions/{id}/resolve` | 解决一条 |
| `DELETE` | `/memory/profile` | 清空画像 |
| `GET` | `/memory/stats` | 账本统计 |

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
