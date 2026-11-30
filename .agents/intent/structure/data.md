# 数据模型

> 数据形状决定模块边界。这里只写当前形状和为什么是这个形状。

## 实体

| 实体 | 关键字段 | 唯一性 | 生命周期 |
|---|---|---|---|
| session | id, tenant_id, user_id, active_agent | id | 创建即存，不删 |
| message | session_id, turn, seq, role, name, content | (session_id, seq) | 只追加，不改不删 |
| fact_ledger | owner, fact_type, fact_key, fact_value, confidence, evidence, session_id | 无 | 只追加 |
| fact_current | owner, fact_key, fact_type, fact_value, ledger_id | (owner, fact_key) | 随账本覆盖 |
| contradiction | owner, fact_key, kind, old_value, new_value, status | 无（open 时按 key 去重） | open → resolved |
| user_habit | owner, habit_key, habit_value | (owner, habit_key) | 覆盖更新 |
| turn_event | session_id, turn, seq, type, agent, detail | (session_id, turn, seq) | 只追加，用于回放 |
| message_feedback | session_id, turn, agent, rating, reason | 无 | 只追加 |
| eval_run / eval_result | set_name, snapshot, total, passed | 无 | 只追加 |

`owner` = `tenant:user`。租户隔离靠它拼在 key 里，不靠每张表加 tenant_id。

## 关系

```
session 1─N message
session 1─N turn_event
session 1─N message_feedback
owner   1─N fact_ledger
owner   1─1 fact_current   （每个 key 一行，指向最新账本行）
owner   1─N contradiction
eval_run 1─N eval_result
```

## 三个必须写清的

- **不可变字段**：`message.content`、`fact_ledger` 整行、`contradiction.old_value/new_value`、`turn_event.detail` 写入后不许改。改事实只能追加新行，"现在是什么"由 `fact_current` 指向最新行表达。
- **删除语义**：无硬删。会话删除未实现，事实不删。**用户要求删除健康数据的路径尚未设计**——这是合规缺口，不是技术债，得单独定。
- **并发**：`message.seq` 由内存消息数推导，靠唯一键兜底，冲突会报错而不是静默覆盖。但**服务端没有会话级锁**，同一会话两个并发请求可能交错。当前假设是"前端一次只发一条"，这个假设没验证过，见 I-006。

## 迁移

结构变更历史在 git 与 `db/mysql/schema.sql`。这里只写当前形状。
