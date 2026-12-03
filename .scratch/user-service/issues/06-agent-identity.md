# 06: 主服务接入身份——身份只从令牌来

**What to build:** 主服务不再看 `X-Tenant-Id`；伪造它不再有任何效果。身份只从 `Authorization: Bearer` 来，**没有令牌就是 401**（ADR-0014 改的，原本是"没带就按匿名处理"）。

**Blocked by:** 03

**Status:** resolved

Gitee: #IL00LM

- [x] `IdentityPort` 有 HTTP 与内存两个 adapter；**不启动 user-service 时，主服务全部单测仍然全绿**
      —— 85 个测试，`ChatIdentityTest` 直接 new 控制器、`RequestIdentityTest` 直接 new 适配器，一个都不连网
- [x] ~~不带令牌问一轮，照常流式回答（匿名）~~ —— **已被 ADR-0014 取代**：无令牌现在 401，不回答
- [x] 带令牌问一轮，落库的会话 `user_id` 是那个账号 —— 实测库里 `user_id` 是登录账号的 uuid
- [x] 伪造 `X-Tenant-Id: other-account` 读不到别人的会话（断言 404 或 401）
      —— 实测：B 带令牌读 A 的会话 404；B 再加一个 `X-Tenant-Id: default` 仍是 404
- [ ] 令牌在流式进行中被删（另一次登录挤掉），**当前这一轮仍然跑完**，下一轮才 401
      —— **没跑过**。结构上成立：鉴权只在 `send` 返回 emitter 之前做一次，之后整轮不再看令牌；
      跑过的是"退出登录后下一轮 401"（实测 200 → 401）。差的是"流式进行中"那个时间窗，手工造不出来
- [x] `X-Tenant-Id` 的读取点全部消失，代码里搜不到这个头
      —— `grep` 0 处；另加 `NoTenantHeaderTest` 扫 `src/main/java`，以后有人接回去会红

## Comments

2026-12-03：范围与代价。

- 删了 `TenantResolver`：租户不再是客户端输入，随身份走。账号落在 `tenant_id='default'`，`user_id` 就是账号 id
  —— ADR-0003 的三段归属键里，第二段先由账号占住，第三段（为谁）留给 07。
- `SessionStore.find(id, tenant, userId)` 新加：只比租户不够，账号都在同一个默认租户下，
  光看租户等于谁都能读别人的会话。
- `GET /sessions` 的 `userId` 查询参数去掉了，`POST /sessions` 的 body 也不再读 —— 归属只能从令牌来。
- 认证服务连不上回 **503 而不是匿名**：降级成匿名会把该归到账号的会话落到无主处，比报错更糟。
- 换掉的旧行为：`X-Tenant-Id` 之前只做格式校验，注释里就写着"真正的身份校验等接入认证后再补"。补上了。

2026-12-03（后补）：**"没令牌按匿名叫"这一半被 ADR-0014 推翻了。** 商品与订单要读档案、挂账号，匿名那条路只服务降级体验却让每个新功能多一个分支，所以整条拆掉：无令牌 401，
`OwnerKey` 不再接受空账号，`Librarian` 里"没有账号就不抽事实"的分支删除。本文保留"当初为什么允许匿名"的记录，见 ADR-0014。
