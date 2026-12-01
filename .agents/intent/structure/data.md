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

---

## 用户服务（v3，独立 schema `health_user`）

服务独立，库也独立：同一个 MySQL 实例（3307）里另开一个 schema。理由是**服务边界要体现在库边界上**，否则将来拆机器时才发现表互相缠着。代价：跨 schema 不能 join——本来也不该 join。

| 实体 | 关键字段 | 唯一性 | 生命周期 |
|---|---|---|---|
| account | id, name, password_hash, status, failed_count, locked_until | name | 建了不删（注销见 `I-012`） |
| member | id, account_id, nickname, relation, is_self, deleted_at | (account_id, nickname) 未删时唯一 | 软删 |
| member_profile | member_id, gender, birth_year, height_cm, weight_kg, allergies, conditions | member_id | 覆盖更新，字段可空 |
| profile_change | member_id, field, old_value, new_value, changed_at, changed_by | 无 | 只追加 |

```
account 1─N member      （含 is_self=1 的那一条，不可删）
member  1─1 member_profile
member  1─N profile_change
```

`allergies` / `conditions` 存 JSON：`NULL` = 没填，`'[]'` = 明确没有。这两个语义必须在库里分开，否则判据 9 的前提就没了。

### 归属编码：owner 加第三段，不加列

`owner` 从 `tenant:user` 变成 `tenant:account:member`。

- **理由**：现有模型的隔离语义就靠 key 拼接（上面第 19 行那句"租户隔离靠它拼在 key 里，不靠每张表加 tenant_id"）。加 `member_id` 列等于换范式，六张带 owner 的表都要动，还要双写期和跨表回填。
- **代价**：owner 变长（VARCHAR(200) 仍够），且拼装规则只能有一个实现（`OwnerKey.of(tenant, account, member)`）——散开拼一处，就会有一条事实漏掉 member 段，而它不会报错，只会被归到某个想不到的人身上。
- **否决了什么**：加 `member_id` 列。更显式、可索引，但要动 6 张表 + 双写 + 回填，换来的只是"少拼一次字符串"。
- **什么情况下重开**：需要把一个成员的事实迁到另一个账号时（现在不做，见 goal「不做家庭共享」）。

迁移是一次幂等 UPDATE：`owner = CONCAT(owner, ':self')`，用"是否已含两个冒号"判断，跑两遍不会叠加。

### 跨服务引用完整性

不建外键，也做不到（两个 schema、两个服务）。约束靠三条：

1. health-agent 只存 owner 里那一段 member id，不存 member 的其他字段
2. 成员软删后，历史事实仍按老 owner 可查（数据不丢），新一轮不再引用——靠校验时拿到 `deleted: true`
3. 不做级联删除：删账号不删事实（这是 `I-012` 的议题，不是这里顺手能定的）

### 三个必须写清的（补充）

- **不可变**：`profile_change` 整行。`account.password_hash` 可改（改密码功能未做）
- **删除语义**：member 软删（`deleted_at` 置位）；account 不删；profile 不物理删，跟随 member 可见性
- **并发**：同一 member 的 profile 并发 PUT，后写覆盖先写，没有乐观锁。单人操作场景下接受，与 `I-006` 是同一类假设（"前端一次只发一条"），都没验证过

