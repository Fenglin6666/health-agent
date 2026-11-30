# 和 Matt 技能怎么接

> [索引](../README.md) · 上一节：[目录与加载](04-workspace.md) · 下一节：[已知缺口](06-gaps.md)

| 阶段 | 用哪些 | 怎么改 |
| --- | --- | --- |
| ① | `grill-with-docs` | 输出改到 `intent/goal.md`、`glossary.md` |
| ② | `to-spec` | **裁剪**：只保留行为与验收，拒绝技术决策 |
| ③ | `codebase-design` | 直接用 |
| ④ | `tdd`、`implement` | 直接用，ticket 挂 B-ID |
| ⑤ | `code-review`、`pr`、`retro` | CR 加"四问 + 追问 why" |
| 旁路 | `prototype` | 只用于原型分支，结论回写，代码不合并 |
| 周期 | `improve-codebase-architecture` | 扫隐性断点 |

**原样保留**：`tdd`、`code-review`、`diagnosing-bugs`、`retro`、`handoff`、`wayfinder`、`triage`、`improve-codebase-architecture`——只作用于 ④⑤ 或周期扫描，不碰上游。

**建议弃用**：`to-questionnaire`、`teach`、`wizard`——与五阶段无接口，或与 ⑥ 重复。

`wait-what` 留着。它不是流程技能，是沟通修复工具，本来就不该有接口，也不占常驻预算。按"有没有接口"来判它，判据就用错了。

## 按阶段安装，不全量挂载

④ 只需要 `tdd` + `code-review`，挂 20 个技能会先烧掉几千 token，还会让 Agent 被无关技能干扰。

**技能是工具，不是收藏。**
