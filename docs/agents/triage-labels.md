# Triage 标签

tracker 是本地 markdown，所以「标签」落在每个 issue 文件顶部的 `Status:` 行，不是远端标签。

| 角色 | `Status:` 取值 | 含义 |
| --- | --- | --- |
| `needs-triage` | `needs-triage` | 待评估 |
| `needs-info` | `needs-info` | 等提出者补充信息 |
| `ready-for-agent` | `ready-for-agent` | 规格齐全，可交给 agent 独立实现 |
| `ready-for-human` | `ready-for-human` | 需要人来做 |
| `wontfix` | `wontfix` | 不做 |

取值与上游的角色名一致，没有改词。技能提到某个角色时，用本表右列的值。

`/wayfinder` 另有两个值，只用在子工单上：`claimed`（已认领）、`resolved`（已解决）。
