# 健康管家 Agent

一个人出现症状、拿到体检报告、或者犹豫某个药能不能吃的时候，**没有能力判断"这事有多严重、下一步该做什么"**。

搜索引擎给的是可能性清单（头痛可能是脑瘤），亲友给的是情绪安慰（没事多喝水），医院给的是事后结论。三者都不为这个判断负责。

这个项目补的是中间那一步：**基于你此刻的描述，判断严重程度，给出可执行的下一步，并说清依据。**

---

## 一、它做什么

| 能力 | 做什么 | 明确不做 |
|---|---|---|
| 问诊 `doctor` | 症状判断、护理建议、什么情况必须就医 | 不下诊断结论 |
| 问药 `pharma` | 说明书字段、用法用量、相互作用、副作用 | 不给儿童与孕妇剂量 |
| 报告 `report` | 化验单指标逐项解读，附参考范围 | 不替代医生读片 |
| 就医 `care` | 挂什么科、附近医院与药店 | 不做挂号撮合 |

四条约束贯穿全部能力，缺一条这个产品就不该上线：

1. **输出必过安全闸门**——"你得了""确诊"这类诊断性措辞在出口被改写，并追加免责声明
2. **急症优先**——命中红旗信号（胸痛+大汗、意识改变、大出血等）时，首句必须是行动指令
3. **模型凭证不进主服务**——密钥只在独立的 `llm-gateway` 进程里
4. **多租户隔离**——健康数据属敏感个人信息，跨租户可见即事故

「不做什么」的每一条都写了原因，见 [`.agents/intent/goal.md`](.agents/intent/goal.md)——**看代码之前先看它**，否则你会到处看到"为什么不做 X"。

---

## 二、现在到哪了

| | |
|---|---|
| 阶段 | 结构（已定：独立 `user-service` + `introspect`，待人签。游标在 [`.agents/work/current.md`](.agents/work/current.md)） |
| 行为契约 | 23 条（`B-001` ~ `B-023`），每条 = 一组测试断言 |
| 已关闭 | T-001（B-007 出口闸门：流式边生成边改写） |
| 下个 ticket | T-002（B-008 v2：推荐品种必须带出处） |
| 单测 | 74 个 `@Test`，`mvn test` |
| 未闭合 | 9 个问题单（`I-002` ~ `I-012`）：2 个在实现阶段待做，6 个卡在意图/行为/结构等决策，1 个待立项 |

这条状态是手写的，不是自动生成的。它只保证**写的时候是真的**。

---

## 三、三条命令跑起来

```bash
docker compose up -d mysql       # MySQL 在 3307，不动本机 3306
mvn clean package -DskipTests    # 首次要打包出两个 jar
./start.bat                      # 检查 Java / jar / MySQL / 端口，逐个拉起，最后开浏览器
```

`start.bat` 会等每个服务健康检查通过再起下一个，通常 30 秒内看到界面。`stop.bat` 按端口杀进程，不依赖进程树。

**没有模型密钥也能跑完整个链路**：脚本找不到 key 就进离线模式（`HA_LLM_OFFLINE=true`），路由、红旗中断、安全闸门都照常执行，只是回答是模板文案。想接真模型，把 `_launch/llm-key.txt.example` 复制成 `llm-key.txt` 填进去。

前置、手动启动的四步、全部环境变量、以及几个会浪费你半小时的坑 → [docs/running.md](docs/running.md)

---

## 四、怎么判断它成立

不看"感觉能用"，看三层评测各自回答什么：

| 层 | 跑什么 | 回答 |
|---|---|---|
| L0 | `mvn test`（74 条） | 代码还对吗 |
| L1 | 断言语料 7 套（路由 / 域外 / 红旗 / 三域 / 药 / 报告 / 就医） | 这条行为还对吗 |
| L2 | 5000 题抽样 ≥100 条 | 整体退步了吗 |

跑批结果带 `snapshot`（模型 + prompt 哈希），**基线只对同一 snapshot 有效**——换模型或改 prompt 后旧基线不可比，这是刻意的。

跑法、语料清单、人工抽检怎么办 → [docs/evaluation.md](docs/evaluation.md)

---

## 五、结构

```
浏览器
  │
  ▼
web :5173                    Vue 3 + Vite，SSE 流式渲染
  │  /api 代理
  ▼
health-agent :8080           access · orchestration · capability · kernel
  │                          safety · memory · knowledge · evaluation
  ├──▶ llm-gateway :8081 ──▶ DeepSeek / 任意 OpenAI 兼容端点（唯一持密钥的进程）
  ├──▶ knowledge-service :8001 ──▶ ES / Neo4j / bge 重排 / OCR
  ▼
MySQL :3307                  会话 / 事件 / 事实 / 评测跑批
```

一句话：**网关把凭证关在一个只做转发的进程里**，主服务只知道地址；**编排分两级**——`AgentRuntime` 决定"这一轮谁答、答不完怎么接"，`AgentKernel` 只管"跑一个 agent 的一步"，所以加一个新能力 = 一份 prompt + 一组工具，不动内核。

模块职责、一轮对话的数据流、包结构、以及**目标结构与当前包名之间的差异**（还没迁移完）→ [docs/architecture.md](docs/architecture.md)

---

## 六、还不成立的地方

写在这里，不假装不存在：

| 缺口 | 影响 |
|---|---|
| 无压测脚本 | "首字 < 2s / 首段 < 6s" 这两条判据验不了 |
| 多轮连贯靠人工抽检 | 判据 5 没有自动化 |
| 药物与适应症匹配无检查 | "感冒吃阿莫西林"抓不到，只能抽检 |
| 出处核查只有 3 条探针 | 撑不起"违规数 = 0"（`I-010`） |
| 判据与语料口径不一致 | 118/104、5 类/15 类（`I-009`） |
| 无 CI 门禁 | 评测靠人手动跑 |

完整清单和归因在 [`.agents/work/issues/`](.agents/work/issues/)。

---

## 七、往哪读

一个入口只回答一类问题，不重复：

| 想知道 | 去 |
|---|---|
| 为什么做这个、成功判据、不做什么 | [`.agents/intent/goal.md`](.agents/intent/goal.md) |
| 每条行为的规格（= 测试规格） | [`.agents/intent/behaviors/`](.agents/intent/behaviors/) |
| 模块怎么分、选了什么、为什么不是别的 | [`.agents/intent/structure/`](.agents/intent/structure/) |
| 代码规范、CR 四问、评测规程、谁能合代码 | [`.agents/rules/`](.agents/rules/) |
| 现在到哪一步、有哪些问题单和 ticket | [`.agents/work/`](.agents/work/) |
| 架构与数据流 | [docs/architecture.md](docs/architecture.md) |
| 启动、配置、踩过的坑 | [docs/running.md](docs/running.md) |
| 接口全表 | [docs/api.md](docs/api.md) |
| 评测怎么跑、基线怎么算 | [docs/evaluation.md](docs/evaluation.md) |
| 这套开发流程本身（五阶段，可复用到别的项目） | [`flow/README.md`](flow/README.md) |

接口速查（不展开）：`POST /api/v1/sessions` 建会话，`POST /api/v1/sessions/{id}/messages` 走 SSE 流式回答，评测走 `/api/v1/evaluation/*`。全表见 [docs/api.md](docs/api.md)。

---

## 许可

MIT
