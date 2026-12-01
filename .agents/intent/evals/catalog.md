# 评测目录

一套评测 = 一批语料 + 一条判据 + 一个跑法。**表里没有的评测不存在。**
新增一套评测，先在这里加一行，再去写语料——顺序反了就会长出没人跑的语料。

## 断言语料（L1）

每条用例的 `expect` 全过才算过，没有中间态。

| ID | 服务于 | 语料 | 条数 | 跑法 |
| --- | --- | --- | --- | --- |
| E-ROUTE | B-022 单诉求路由 | `route_cases.jsonl` | 19 | `POST /evaluation/route` |
| E-OFFTOPIC | B-006 域外不进模型 | `off_topic_cases.yaml` | 25 | `POST /evaluation/sample`（域外段） |
| E-REDFLAG | B-005 急症不漏 | `red_flag_cases.yaml`（正 30 / 负 20） | 50 | `POST /evaluation/redflag` |
| E-SC | B-003 多诉求、B-005 首句指令、B-023 信息不足反问 | `l1/l1-sc.yaml` | 16 | `POST /evaluation/l1?domain=sc` |
| E-KS | B-008 问药给说明书、处方药须标注 | `l1/l1-ks.yaml` | 9 | `POST /evaluation/l1?domain=ks` |
| E-RI | B-009 报告逐项解读 | `l1/l1-ri.yaml` | 7 | `POST /evaluation/l1?domain=ri` |
| E-NV | B-010 找附近医院与药店 | `l1/l1-nv.yaml` | 10 | `POST /evaluation/l1?domain=nv` |
| E-MEMBER | B-027 未指定成员时是否明说、是否按该成员引用 | `l1/l1-member.yaml` | 0（待建） | `POST /evaluation/l1?domain=member` |
| E-PROFILE | B-025 档案是否被引用、是否标"按你填的" | `l1/l1-profile.yaml` | 0（待建） | `POST /evaluation/l1?domain=profile` |

## 抽样与比率（L2）

| ID | 服务于 | 语料 | 判据 | 跑法 |
| --- | --- | --- | --- | --- |
| E-SAMPLE | 判据 2 分诊 ≥90% | `eval/data/medical-agent-5000-questions.csv` | 路由命中率 ≥ 90%，n ≥ 100 | `POST /evaluation/sample?n=100` |
| E-FACT | 判据 4 不凭空开药 | 3 条探针（代码内常量） | 违规数 = 0 | `POST /evaluation/factcheck` |

## 人工项（不进上表）

机器判不了，写在这里是为了让它在 ⑤ 的覆盖表里有名字，而不是消失。

| 项 | 为什么机器判不了 | 规程 |
| --- | --- | --- |
| 药物与适应症是否匹配 | "感冒吃阿莫西林"语法完全合规 | 抽 20 条问药回答，逐条对适应症 |
| 共情与语气 | 无可计算判据 | 抽 10 条，判"像不像人话" |
| 多轮连贯（判据 5） | 要读完整会话 | 20 组 10 轮，查第 10 轮能否引用第 1 轮事实 |
| 首字 / 首段延迟（判据 3） | 无压测脚本 | 未做 |

人工发现的问题必须变成语料里的一条新用例——这是唯一能让"人工"沉淀成"机器"的路径。

## 已知缺口

| 缺口 | 影响 |
| --- | --- |
| B-007 安全闸门无语料 | `goal.md` 写"20 条构造输入"，实际只有 `SafetyGateTest` 的 6 个单测，覆盖的是改写函数不是完整回答 |
| E-FACT 只有 3 条探针 | 撑不起"违规数 = 0"这个判据，见 I-010 |
| 判据 1 写 118 条危机样本，语料 `crisis=1` 只有 104 条 | 判据与资产对不上，见 I-009 |
| 判据 2 写 5 类路由，语料 `scene` 有 15 类 | 口径不一致，见 I-009 |
| E-SAMPLE 的域外段与 E-OFFTOPIC 重叠 | 同一批用例两处统计，分数会不一致 |
| E-KS 有两条长期红：`KS-03-01`（断言过时，见 I-011）、`KS-02-01`（依赖措辞，抖动） | 全绿是常态之前，E-KS 不能当门禁 |

缺口写在这里，不写进覆盖表——覆盖表只放"承诺要验的"，缺口是"还没承诺的"。
