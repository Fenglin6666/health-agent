# Issue tracker: 本地 markdown

规格与工单是这个仓库里的 markdown 文件，**不推远端**。

## 存放约定

- 一个功能一个目录：`.scratch/<feature-slug>/`
- 规格是 `.scratch/<feature-slug>/spec.md`
- 工单一个文件一张：`.scratch/<feature-slug>/issues/<NN>-<slug>.md`，从 `01` 编号，**不要合成一个总工单文件**
- 三态记在每个 issue 文件顶部的 `Status:` 行（取值见 `triage-labels.md`）
- 讨论追加到文件底部的 `## Comments` 段

`.scratch/` **要提交**，不要加进 `.gitignore`——它就是 tracker 本体，不提交等于没记。

## 这个仓库里另外三处，别混用

| 位置 | 是什么 | 状态 |
| --- | --- | --- |
| `.scratch/` | 进行中的规格与工单 | **唯一活跃的 tracker** |
| `.agents/specs/` | 已实现功能的规格（`001`–`005`） | 冻结，不再新增 |
| `docs/issues/` | 迁移前的存量问题单（`I-001`–`I-012`） | 只读 |
| `docs/agents/` | 这套配置本身 | 配置 |

新增规格一律进 `.scratch/`。

## 技能说「发布到 issue tracker」时

在 `.scratch/<feature-slug>/` 下建文件，目录不存在就建。

## 技能说「取回对应工单」时

按路径读文件。通常我会直接给路径或编号。

## Wayfinding（`/wayfinder` 用）

- **地图**：`.scratch/<effort>/map.md`，装 Notes / Decisions-so-far / Fog
- **子工单**：`.scratch/<effort>/issues/NN-<slug>.md`，从 `01` 编号，问题写正文里。另有 `Type:` 行记类型（`research`/`prototype`/`grilling`/`task`），`Status:` 行记 `claimed`/`resolved`
- **阻塞**：顶部 `Blocked by: NN, NN` 一行。它列的文件全部 `resolved` 才算解除
- **就绪前沿**：扫 `.scratch/<effort>/issues/`，取未关闭、无阻塞、无人认领的，**编号小的优先**
- **认领**：动手前先写 `Status: claimed` 并保存
- **解决**：文件底部加 `## Answer` 写答案，改 `Status: resolved`，再把上下文指针（要点 + 链接）追加到 `map.md` 的 Decisions-so-far
