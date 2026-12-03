# 06: 主服务接入身份——有令牌认账号，没令牌按匿名叫

**What to build:** 主服务不再看 `X-Tenant-Id`；伪造它不再有任何效果。请求带令牌就认它对应的账号，没带就按匿名处理。两条路都能正常问诊——急症的人不该被登录页挡住。

**Blocked by:** 03

**Status:** resolved

Gitee: #IL00LM

- [x] `IdentityPort` 有 HTTP 与内存两个 adapter；**不启动 user-service 时，主服务全部单测仍然全绿**
      —— 85 个测试，`ChatIdentityTest` 直接 new 控制器、`RequestIdentityTest` 直接 new 适配器，一个都不连网
- [x] 不带令牌问一轮，照常流式回答（匿名）—— 实测 SSE 有 `token` / `done` / `turn_end`，库里 `user_id='local'`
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
