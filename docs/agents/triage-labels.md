# Triage 标签

tracker 是本地 markdown，所以「标签」落在每个 issue 文件顶部的 `Status:` 行，不是远端标签。

| 角色 | `Status:` 取值 | 含义 | Gitee `state` |
| --- | --- | --- | --- |
| `needs-triage` | `needs-triage` | 待评估 | `open` |
| `needs-info` | `needs-info` | 等提出者补充信息 | `open` |
| `ready-for-agent` | `ready-for-agent` | 规格齐全，可交给 agent 独立实现 | `open` |
| `ready-for-human` | `ready-for-human` | 需要人来做 | `open` |
| `wontfix` | `wontfix` | 不做 | `closed` |

取值与上游的角色名一致，没有改词。技能提到某个角色时，用本表右列的值。

`/wayfinder` 另有两个值，只用在子工单上：`claimed`（已认领）、`resolved`（已解决）。`claimed` 映到 `progressing`，`resolved` 映到 `closed`。

**Gitee 企业议题打不了标签**（详见 `issue-tracker.md`），所以最右列是唯一的映身位。五个角色压到三个 `state` 里，区分度靠正文顶部那行 `**Status:**`——它随正文一起同步过去，在网页上看得见。
