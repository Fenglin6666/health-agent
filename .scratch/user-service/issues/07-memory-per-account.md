# 07: 记忆按账号隔离

**What to build:** 说过一次的症状和过敏史，换到下一个会话还记着；而换个账号进来，一点都看不到。匿名时问的话不留记忆——那段对话只活在这一次里。

**Blocked by:** 06

**Status:** resolved

Gitee: #IL00LN

- [x] 匿名问一轮，`fact_ledger` 不增加（这条是 ADR-0009 的落地点）
      —— 单测 `MemoryPerAccountTest.anAnonymousTurnWritesNoFacts`；实测匿名会话问一轮，SSE 正常推完，账本 788 行前后不变
- [x] 登录后问一轮，账本增加，归属键里含该账号
      —— 单测 `aSignedInTurnWritesFactsUnderThatAccount`（写入的键是 `default:acc-alice:self`）。
      **真实模型没跑过**：本机没配 `LLM_API_KEY`，离线桩返回自然语言、抽不出事实，所以"账本增加"只在桩模型下验过
- [x] 换一个账号登录，读画像看不到上一个账号的任何事实
      —— 实测：给 A 的归属键种一条青霉素过敏，A 读画像 1 页；B 带自己的令牌读 0 页；
      B 再带 `?userId=<A 的 uuid>` 仍读 0 页（旧参数已经不认了）
- [x] 同一账号换个会话，上一轮抽到的事实出现在本轮画像里
      —— 单测 `theSameAccountInAnotherSessionStartsWithItsFacts`：新会话的 `profile_digest` 里含 `青霉素`
- [x] "`user_id` 为空就跳过抽取"这个判断**只写在一处**，不许在别的层再判一次
      —— 判断只有 `OwnerKey.ofAccount` 一处，返回 `Optional.empty()`；`Librarian` 只是消费它。
      代码里另外两处判空不是这个判断：`HabitStore` 实现的入参守卫（边界判空），
      和 `GET /sessions` 对匿名不列列表（见下，是另一条规则）

## Comments

2026-12-03：范围与代价。

- **匿名不再是 `local`**。06 把匿名会话落成 `user_id='local'`，那是个人名不是匿名——真正的账号叫 local 时就会串。
  现在匿名是空串，`Session.memoryOwner()` 为空，账本、画像、习惯都挂不上去。06 的验证项里那句 `user_id='local'` 由本条覆盖。
- **归属键从两段补到三段**（ADR-0003）：`tenant:account:member`，第三段现在恒为 `self`。
  拼接只有 `OwnerKey` 一处；段内出现冒号直接抛异常——放进去会被读成四段，"这条事实归谁"从此说不清，而且不会报错。
- **`MemoryController` 的 `tenantId` / `userId` 查询参数删了**（画像、矛盾列表、清空画像三处）。
  之前谁都能用 `?userId=<别人的 uuid>` 读别人的档案，这比 401 更糟：它看起来像正常工作。
  现在归属只从令牌来，匿名读到的是空档案（空串不可能是任何人的归属键，所以不会串到别人）。
- **`POST /memory/contradictions/{id}/resolve` 加了归属核对**：`ContradictionStore.find(id, owner)`，
  `owner` 一起进 WHERE。之前只按 id 认，猜对 id 就能改别人的待确认项。认不出归属返回 404，和"不存在"同一个答案。
- **`GET /sessions` 对匿名返回空列表**。匿名会话的 `user_id` 都是空串，照常查会把所有访客的对话列给彼此看。
  代价是匿名用户看不到自己刚聊过的会话——ADR-0009 本来就写了"会话列表里也翻不到第二次"。
- **老数据迁移**：`schema.sql` 末尾四行 `UPDATE ... WHERE owner NOT LIKE '%:%:%'`，跑两遍不叠加。
  实测本地库 786 行（含 `default:local`）全部补成三段，`fact_current` / `user_habit` 的主键没撞。
  顺序有要求：**先跑 schema.sql 再启新版本**——反过来的话，同一条事实会同时有两段键和三段键，`fact_current` 的主键会挡住 UPDATE。
- 全仓库 155 个测试（health-agent 95 + user-service 54 + llm-gateway 6）全绿，新增 10 个。
- **2026-12-03 追加：匿名这条被 ADR-0014 推翻**。本单前两条（匿名不落账本、`user_id` 为空跳过抽取）
  描述的行为已经不存在了——无令牌请求在进业务之前就 401，归属键拿到空账号直接抛异常。
  三段键、`OwnerKey` 一处拼接、画像接口只认令牌这几条仍然成立。
