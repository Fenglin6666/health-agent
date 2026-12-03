# Issue tracker: 本地 markdown

规格与工单是这个仓库里的 markdown 文件，**不推远端**。

## 存放约定

- 一个功能一个目录：`.scratch/<feature-slug>/`
- 规格是 `.scratch/<feature-slug>/spec.md`
- 工单一个文件一张：`.scratch/<feature-slug>/issues/<NN>-<slug>.md`，从 `01` 编号，**不要合成一个总工单文件**
- 三态记在每个 issue 文件顶部的 `Status:` 行（取值见 `triage-labels.md`）
- 讨论追加到文件底部的 `## Comments` 段

`.scratch/` **要提交**，不要加进 `.gitignore`——它就是 tracker 本体，不提交等于没记。

## Gitee 是投影，不是第二个 tracker

`.scratch/` 是**唯一真相**：内容和状态都只在这里改。Gitee 议题是它的投影，用来看看板、在手机上看进度。单向、可重跑、幂等。

```bash
python tools/sync_gitee_issues.py user-service            # 真同步
python tools/sync_gitee_issues.py user-service --dry-run  # 只打印要做什么
```

配置在 `.scratch/<feature>/gitee.json`：`owner`（企业空间地址）、`repo`、`program`（项目 ID）、`parent`（父议题编号）。11 张种子工单都挂在同一条需求下面，看板上就是一组子任务。

- 脚本只读文件、只写 Gitee。**唯一会写回文件的是 `Gitee: #IL00LH` 那一行**，它是幂等键——第二次跑靠它更新，不会重复创建
- `**Status:**` 映射到议题 `state`（`open` / `progressing` / `closed`），取值表见 `triage-labels.md`
- 令牌从 `_launch/gitee-token.txt` 读，或环境变量 `GITEE_TOKEN`

### 这个仓库是企业空间，接口有三处不一样

`chengdushiyishuntongjiancai` 是**企业空间**不是个人账号，工单是「敏捷研发」的企业议题，**挂项目（program）不挂仓库**。踩过的三处：

| 坑 | 表现 | 正确做法 |
| --- | --- | --- |
| 创建端点错位 | `POST /repos/{owner}/{repo}/issues` → 404 `{"message":"project or enterprise"}`；同路径 `GET` 反而 200 返回空数组（不报错，只是看不到） | `POST /repos/{owner}/issues`，`owner` 填空间地址，`program` 和 `repo` 放表单里。官方 swagger 的企业议题段落里没列这个端点 |
| 编号不是数字 | `IKYW3H`、`IL00LH` | `Gitee:` 行存字符串，正则用 `\S+` |
| **打不了标签** | PATCH 带 `labels` 被静默忽略；`/issues/{n}/labels` 的 POST 恒 400 `Problems parsing JSON`；只有 DELETE 能返回 204 | 放弃标签，状态只走 `state`。`Status:` 的原文留在正文里 |

另外：企业议题**没有 DELETE 接口**，建错了只能关掉（`state=closed`）或去网页上删。

**不要在 Gitee 上直接改工单内容或标题**——下一次同步会覆盖掉。可以在 issue 里评论，评论不会被覆盖。

**不要反过来同步**（Gitee → 文件）。方案 B 的失败模式就是"两边都能改"，一旦双向，两份都不能信。要改状态，改文件里的 `Status:` 行，然后跑一次脚本。

Gitee 个人版没有原生阻塞依赖，企业议题也没有——`Blocked by` 在 Gitee 上只是一行文字，机器排不出就绪前沿——**要看前沿就看 `.scratch/` 里的文件**。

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
