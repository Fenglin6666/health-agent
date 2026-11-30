# 开发流程 v1

> 每个阶段只回答一个 why。答不上来，就不许进下一阶段。
> 因果链不是一份文档，是这五个问题的接力。

## 五阶段

| # | 阶段 | 要回答的 why | 产物 | 出口判据 | 谁签字 |
| --- | --- | --- | --- | --- | --- |
| ① | [意图](docs/02-stages/1-intent.md) | 为什么做这个 | `.agents/intent/goal.md` | 五字段齐全 + 三条检查 | 你 |
| ② | [行为](docs/02-stages/2-behavior.md) | 为什么是这些行为 | `.agents/intent/behaviors/B-*.md` | 三类覆盖 | 你 |
| ③ | [结构](docs/02-stages/3-structure.md) | 为什么这样分 | `.agents/intent/structure/` | 三测试 + 接口五件事 | 你 |
| ④ | [实现](docs/02-stages/4-implement.md) | 为什么这样写 | 代码 + 测试 | 三段测试 + 不越界 | AI 自答，你 CR |
| ⑤ | [对账](docs/02-stages/5-reconcile.md) | 为什么认为它成立 | 覆盖表 + 归因结论 | 覆盖表无空行 | 脚本核对，你判断 |
| ⑥ | [上线](docs/02-stages/6-release.md) | （暂缓） | — | — | — |

## 怎么进

| 场景 | 从哪进 | 详见 |
| --- | --- | --- |
| 新建项目 | ① | [入口](docs/01-entry.md) |
| 加功能 | ② | 同上 |
| 修问题 | ⑤ | 同上 |
| 线上救火 | 直接改，标 `hotfix:` | 同上 |
| 验证值不值得做 / 能不能做 | 原型分支，不进主流程 | [原型通道](docs/01-entry.md#原型通道旁路不进主流程) |

## 跨阶段规则

| 规则 | 一句话 | 详见 |
| --- | --- | --- |
| why | 想的时候处处问，写的时候只写断点 | [规则](docs/03-rules.md#一why-怎么写) |
| 注释 | 每处 ≤ 1 行，超出拆函数 | [规则](docs/03-rules.md#二注释怎么处理) |
| 变更 | 增量长分支、修订标 superseded、移除清孤儿 | [规则](docs/03-rules.md#三变更怎么处理) |

## 参考

- [目录结构与加载协议](docs/04-workspace.md)：`.agents/` 放什么、按任务读什么
- [和 Matt 技能怎么接](docs/05-skills.md)：哪个阶段用哪个 skill
- [已知缺口](docs/06-gaps.md)：没做的部分显式存在

**这些文档不常驻上下文。** 常驻的只有 `goal.md` + `coding.md` + 当前阶段那一份，约 1,400 字；本目录按需查阅。
