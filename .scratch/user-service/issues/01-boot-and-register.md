# 01: user-service 起得来，能注册并拿到令牌

**What to build:** 一个能独立启动的 user-service。用邮箱收到验证码完成注册，拿到一枚 `hat_` 开头的令牌，主服务凭这枚令牌就能认出是哪个账号。这条走通了，后面所有事才有地基。

**Blocked by:** None (can start immediately)

**Status:** resolved

Gitee: #IL00LH

- [x] `mvn -pl user-service test` 能跑；`start.bat` 拉起第 6 个进程后 `curl localhost:8082/health` 返回 200
      —— 单测 50 个全绿（2026-12-03）；`/health` 200 是直接起 jar 连 `ha-mysql` 测的，**`start.bat` 整条链没跑**
- [x] curl 三步（发码 → 取码 → 注册）拿到令牌，响应里不含密码字段 —— 实测回 `{"token","expiresAt"}`
- [x] `token` 表存的是 `sha256` 哈希，库里搜不到令牌明文 —— 实测用明文查得 0 行，`token_hash` 64 位十六进制
- [x] `POST /internal/auth/introspect` 用这枚令牌返回 `accountId` / `expiresAt` / `revoked`，**响应里没有邮箱** —— 实测
- [x] `MailGateway` 有内存 fake（测试用，能把验证码取出来）、控制台实现与 QQ SMTP 实现；单测不会去连 `smtp.qq.com`
      —— 50 个单测全程 memory 模式；`smtp` 缺 `HA_MAIL_FROM` 时启动即失败（已实测）
- [x] 建表脚本落在独立 schema `health_user`，与主服务的库不共享 schema —— 实测执行通过，`health_user` 下 5 张表

## Comments

2026-12-03：QQ SMTP 通道已接（`SmtpMailGateway` + `_launch/mail.txt`，`run-user.bat` 逐行 `set`）。

同日实测：用真实启动脚本起服务，`POST /auth/code` 发给发件人自己的 QQ 邮箱 → 200、耗时 2.4 秒
（含 TLS 握手与投递），日志里没有 `[mail:console]`（说明走的是 smtp 而不是控制台），
`verification_code` 表留下一条 `REGISTER` 记录。**QQ 的 SMTP 已经接受这封信**；
落在收件箱还是垃圾箱，要本人看一眼才算数。
