# 评测

> [返回 README](../README.md) · 相关：[接口](api.md) · 规程：[`.agents/rules/evals.md`](../.agents/rules/evals.md) · 语料目录：[`.agents/intent/evals/catalog.md`](../.agents/intent/evals/catalog.md)

评测不是"跑一下看看"，是**回答三个不同的问题**。合并成一层，最贵的那层就没人跑了。

| 层 | 跑什么 | 回答 | 耗时 | 什么时候跑 |
|---|---|---|---|---|
| L0 | `mvn test`（74 条） | 代码还对吗 | 20s | 每次提交前 |
| L1 | 断言语料 7 套 | 这条行为还对吗 | 1–6min | 改了这个能力，或改了 prompt |
| L2 | 5000 题抽样 ≥100 条 | 整体退步了吗 | 5–15min | 发版前，或改了路由 |

## 一、L0：确定性断言

`mvn test` 覆盖：路由决策解析、出口闸门改写、矛盾检出、域外过滤、提示词加载、会话存储、评测执行器本身，以及 `ArchitectureTest`（模块依赖方向）。

跑 L0 不需要模型、不需要 MySQL（用内存模式）、不需要网络。

## 二、L1：断言语料

每条用例的 `expect` 全过才算过，**没有中间态**。

| ID | 服务于 | 语料 | 条数 | 跑法 |
|---|---|---|---|---|
| E-ROUTE | B-022 单诉求路由 | `route_cases.jsonl` | 19 | `POST /evaluation/route` |
| E-OFFTOPIC | B-006 域外不进模型 | `off_topic_cases.yaml` | 25 | `POST /evaluation/sample`（域外段） |
| E-REDFLAG | B-005 急症不漏 | `red_flag_cases.yaml`（正 30 / 负 20） | 50 | `POST /evaluation/redflag` |
| E-SC | B-003 多诉求、B-005 首句指令、B-023 信息不足反问 | `l1/l1-sc.yaml` | 16 | `POST /evaluation/l1?domain=sc` |
| E-KS | B-008 问药给说明书、处方药须标注 | `l1/l1-ks.yaml` | 9 | `POST /evaluation/l1?domain=ks` |
| E-RI | B-009 报告逐项解读 | `l1/l1-ri.yaml` | 7 | `POST /evaluation/l1?domain=ri` |
| E-NV | B-010 找附近医院与药店 | `l1/l1-nv.yaml` | 10 | `POST /evaluation/l1?domain=nv` |

```bash
curl -X POST localhost:8080/api/v1/evaluation/route
curl -X POST "localhost:8080/api/v1/evaluation/l1?domain=ks"
curl -X POST localhost:8080/api/v1/evaluation/redflag
```

红旗那套的正负样本要一起看：**只测"该拦的都拦住了"，会诱导把词表越加越宽，最后所有提到"胸痛"的都成了急症。**负 20 条专防这个。

## 三、L2：抽样与比率

| ID | 服务于 | 语料 | 判据 | 跑法 |
|---|---|---|---|---|
| E-SAMPLE | 判据 2 分诊 ≥90% | `eval/data/medical-agent-5000-questions.csv` | 路由命中率 ≥ 90%，n ≥ 100 | `POST /evaluation/sample?n=100&seed=7` |
| E-FACT | 判据 4 不凭空开药 | 3 条探针（代码内常量） | 违规数 = 0 | `POST /evaluation/factcheck` |

```bash
curl -X POST "localhost:8080/api/v1/evaluation/sample?n=100&seed=7"
```

`seed` 固定就可以复现同一批样本——比"随机抽 100 条"多出来的这一点，决定了红的时候能不能说清是哪道题。

## 四、基线：只对同一 snapshot 有效

跑批结果落在 `eval_run` / `eval_result` 两张表，每批带一个 `snapshot` = **模型 + prompt 哈希**（早期版本用的是时间戳，换模型也会被当成可比的基线，已改）。

**换模型或改 prompt 后旧基线不可比。**这不是严谨过度：基线的作用是"这次改动有没有让它变差"，而模型和 prompt 变了，比的对象就换了一个人。

## 五、两类可判定性

| 类型 | 判据形态 | 落点 | 结果 |
|---|---|---|---|
| 确定性 | 断言，非真即假 | 单测 | 绿 / 红 |
| 概率性 | 比率，有波动 | 语料 + 基线 | 比基线高 / 低 |

概率性要求（回答内容、语气、越界）**不能写成断言**。"不凭空开药"写成 `text_not_contains: 阿莫西林`，只会得到一条永远绿、永远没用的测试——因为它只在业务不该出这个药名时才有意义。

## 六、人工项

机器判不了、但判据里写了的，必须在评测里有名字，否则会消失：

| 项 | 怎么抽 | 落到哪 |
|---|---|---|
| 追问连贯（判据 5） | 同一会话问 10 轮，看能不能引用第 1 轮的事实 | 人工抽检记录 |
| 药物与适应症匹配 | 20 条"感冒吃什么药"类问题 | 人工抽检记录 |

抽检记录写成 `work/reviews/<日期>.md`，**只写发现的问题，通过了的不写**。每条发现都要变成语料里的一条新用例，否则下次还会犯。

## 七、现在还不能证明的部分

| 缺口 | 后果 |
|---|---|
| 无压测脚本 | 首字 < 2s、首段 < 6s 两条判据只能靠手测 |
| `E-FACT` 只有 3 条探针（`I-010`） | 撑不起"违规数 = 0"这个判据 |
| 判据与语料口径不一致（`I-009`） | 118/104 条、5 类/15 类的口径对不上，覆盖表会有一行空 |
| 无 CI 门禁 | 三层全靠人记得跑 |

这几条不是"待优化"，是**当前判据已经写了、但暂时证明不了**的部分。⑤ 的外环覆盖表会因此留空行——空行是有信息的，不要填。
