# 归属键加第三段，不给表加 member_id 列

`owner` 从 `tenant:user` 变成 `tenant:account:member`。六张带 `owner` 的表（`fact_ledger` / `fact_current` / `contradiction` / `user_habit` 等）结构一行不动，只做一次幂等 UPDATE：`owner = CONCAT(owner, ':self')`，用"是否已含两个冒号"判断，跑两遍不叠加。

现有模型的隔离语义本来就靠 key 拼接——租户隔离不靠每张表加 `tenant_id`，靠它被拼进 key。加一列等于换范式。

## 否决了什么

- **给六张表加 `member_id` 列**：更显式、可索引、能加外键约束，但要动六张表 + 双写期 + 跨表回填，换来的只是"少拼一次字符串"。而外键本来就建不了——两个 schema、两个服务。

## 代价

拼接规则只能有一个实现（`OwnerKey.of(tenant, account, member)`）。散开拼一处，就会有一条事实漏掉 member 段——**它不会报错，只会被归到某个想不到的人身上**。这是这条决定最贵的地方，靠编码约定和 code review 守，没有编译器帮你。

## 什么情况下重开

需要把一个成员的事实迁到另一个账号时（现在不做，见规格 005「不做家庭共享」）。
