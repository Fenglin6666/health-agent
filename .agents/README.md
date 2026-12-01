# 项目知识目录

放**这个项目独有、换个项目就不能用**的知识。hook、MCP 配置、通用 skill 不属于这里。

## 加载顺序

1. `intent/goal.md` + `work/current.md` — 每次会话必读
2. `intent/behaviors/` 里任务命中的那一条 + 它的上游
3. 需要结构时，只读 `intent/structure/overview.md` 的模块表
4. `grep pits/` — 只在遇到熟悉的问题时

单次不超过 5 个文件。**`pits/`、`stack.md`、历史版本永不默认加载。**

**跨行为任务**（命中 ≥ 2 条 B）：别逐条整篇读，先看模块表定位，再只抽每条 B 的首行标题 + 触发/结果。仍超预算就先写一段 ≤200 字的行为交集摘要，带摘要往下走。摘要可落盘，但必须写明覆盖的 B-ID 全集——任一条 `superseded` 即作废。

## 流程说明书

每个阶段回答什么 why、出口判据、跨阶段规则，在 [`../flow/`](../flow/README.md)。按需查，不常驻。

## 一条底线

写代码的人没有合并权。见 `rules/roles.md`。

## 目录速查

| 路径 | 谁写 | 什么时候写 |
| --- | --- | --- |
| `intent/goal.md` | 人签字 | ① 一次，之后只在目标变更时开 v2 |
| `intent/glossary.md` | AI 起草 | ① 列歧义词，② 每条行为补定义 |
| `intent/behaviors/B-*.md` | AI 起草，人签字 | ② 一条行为一个文件 |
| `intent/evals/catalog.md` | AI 起草，人签字 | ② 给概率性行为绑语料 |
| `intent/structure/*` | AI 起草，人签字 | ③ 模块 / 选型 / 数据模型 |
| `rules/*` | 人改 | 规则漂移时，不是每次提交 |
| `work/current.md` | AI 维护 | 阶段切换时，只写三行 |
| `work/issues/I-*.md` | AI 起草 | ⑤ 归因产生，或跑起来发现 |
| `work/tickets/T-*.md` | AI 起草 | ④ 开工前 |
| `work/reviews/<日期>.md` | 人写 | 人工抽检后，只记发现的问题 |
| `pits/*` | AI 起草 | 同一个坑踩第二次 |
