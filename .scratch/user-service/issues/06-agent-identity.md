# 06: 主服务接入身份——有令牌认账号，没令牌按匿名叫

**What to build:** 主服务不再看 `X-Tenant-Id`；伪造它不再有任何效果。请求带令牌就认它对应的账号，没带就按匿名处理。两条路都能正常问诊——急症的人不该被登录页挡住。

**Blocked by:** 03

**Status:** ready-for-agent

Gitee: #IL00LM

- [ ] `IdentityPort` 有 HTTP 与内存两个 adapter；**不启动 user-service 时，主服务全部单测仍然全绿**
- [ ] 不带令牌问一轮，照常流式回答（匿名）
- [ ] 带令牌问一轮，落库的会话 `user_id` 是那个账号
- [ ] 伪造 `X-Tenant-Id: other-account` 读不到别人的会话（断言 404 或 401）
- [ ] 令牌在流式进行中被删（另一次登录挤掉），**当前这一轮仍然跑完**，下一轮才 401
- [ ] `X-Tenant-Id` 的读取点全部消失，代码里搜不到这个头
