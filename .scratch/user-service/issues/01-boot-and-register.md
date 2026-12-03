# 01: user-service 起得来，能注册并拿到令牌

**What to build:** 一个能独立启动的 user-service。用邮箱收到验证码完成注册，拿到一枚 `hat_` 开头的令牌，主服务凭这枚令牌就能认出是哪个账号。这条走通了，后面所有事才有地基。

**Blocked by:** None (can start immediately)

**Status:** ready-for-agent

Gitee: #IL00LH

- [ ] `mvn -pl user-service test` 能跑；`start.bat` 拉起第 6 个进程后 `curl localhost:8082/health` 返回 200
- [ ] curl 三步（发码 → 取码 → 注册）拿到令牌，响应里不含密码字段
- [ ] `token` 表存的是 `sha256` 哈希，库里搜不到令牌明文
- [ ] `POST /internal/auth/introspect` 用这枚令牌返回 `accountId` / `expiresAt` / `revoked`，**响应里没有邮箱**
- [ ] `MailGateway` 有内存 fake（测试用，能把验证码取出来）与控制台实现（本地开发打印验证码）；单测不会去连 `smtp.qq.com`
- [ ] 建表脚本落在独立 schema `health_user`，与主服务的库不共享 schema
