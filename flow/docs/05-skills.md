# 技能接口

> [索引](../README.md) · 上一节：[目录与加载](04-workspace.md) · 下一节：[线上反馈](06-runtime.md)

**技能挂在它发生的那一页。** 每个阶段文档开头的「开工」块是唯一权威——那里写着用哪个 skill、第一句说什么、什么时候换下一个。这一页只回答两个问题：装了哪些、为什么不装另外一些。

## 阶段 → 技能（索引，不含指令）

| 阶段 | 技能 | 作用 |
| --- | --- | --- |
| ① 意图 | `grill-with-docs`、`domain-modeling` | 拷问并落盘；后者管术语 |
| ② 行为 | `to-spec`、`domain-modeling` | 裁成规格，拒绝技术决策 |
| ③ 结构 | `codebase-design` | 切模块，先给代价再给结论 |
| ④ 实现 | `to-tickets`、`tdd`、`implement-spec`、`diagnosing-bugs` | 切纵向切片；红绿；诊断卡住的红 |
| ⑤ 对账 | `code-review`、`pr` | 四问 + 追问 why；收尾开 PR |
| 旁路 | `prototype`、`research` | 只回写结论，产物不进主流程 |
| 线上 | —— | [线上反馈](06-runtime.md) 的链路目前是手动的 |

## 装了但不进阶段的

| skill | 为什么不进 |
| --- | --- |
| `ask-matt`、`grill-me` | 元技能：用来问"我该用什么流程"，不是流程本身 |
| `wizard` | 交互式走一遍配置步骤，与五阶段无接口 |
| `to-questionnaire`、`teach` | 面向需求收集与教学，⑥ 之外无处挂 |
| `writing-for-agents` | 写 Agent 文档的规范，做这套模板时用，做项目时不用 |
| `setup-matt-pocock-skills` | 一次性配置，装完就完 |

## 周期用的（不属于某一次交付）

`retro` 每个里程碑后复盘 · `improve-codebase-architecture` 定期扫隐性断点 · `triage` 处理堆起来的 issue · `wayfinder` 找方向 · `handoff` 换上下文时交接 · `wait-what` 沟通跑偏时拉回来

这些按需调用，不挂进任何阶段——它们管的是"每隔一段时间"，不是"这一次怎么做"。

## 按阶段安装，不全量挂载

④ 只需要 `to-tickets` + `tdd`，挂 20 个技能会先烧掉几千 token，还会让 Agent 被无关技能干扰。

**技能是工具，不是收藏。**
