# 03: 登录、退出登录、旧令牌失效

**What to build:** 用邮箱加密码登录，拿到令牌。同一个账号在别处登录，这里的令牌立刻作废——这是"单设备"的全部含义。连续输错会被锁，账号不存在与密码错误给出同一个答复。

**Blocked by:** 01

**Status:** resolved

Gitee: #IL00LJ

- [x] 邮箱加密码登录返回令牌，`introspect` 能通过 —— `LoginLogoutTest.loginReturnsATokenThatIntrospects`
- [x] 同一账号再登录一次，**第一枚令牌 `introspect` 返回 401**（`account_id` 唯一约束落地）—— `loggingInAgainKillsThePreviousDevice`；curl 实测 old=401 new=200
- [x] 连续 5 次密码错后锁 5 分钟，返回 423；第 6 次即使密码正确也被拒 —— `fiveWrongPasswordsLockTheAccountForFiveMinutes`；实测库里 `failures=5` 且 `locked_until` 非空
- [x] 密码错误与邮箱不存在返回**同一个 401**，响应体逐字节一致 —— `unknownEmailAndWrongPasswordAreIndistinguishable`
- [x] 退出登录后当前令牌 `introspect` 返回 401 —— `logoutMakesTheCurrentTokenUseless`；curl 实测
- [x] 验证码错误单独计数，不消耗密码的失败次数 —— `ResetPasswordTest.wrongResetCodesDoNotLockTheLoginPath`
      （这条要在重设密码那条路上才验得出来，所以结果写在 04 的套件里）

## Comments

2026-12-03：两个补充决定。

1. 失败计数存 `login_failure` 表而不是内存——服务要能水平扩，重启一次把锁清空等于没有锁。
2. 邮箱不存在时也走一遍 bcrypt（`PasswordHasher.matchAgainstDecoy`）。响应体已经一样了，但耗时不一样同样是枚举口。
3. `X-Forwarded-For` **不认**：它由调用方自己填，信它等于让人换着值绕过锁定。

2026-12-03 复查补进来的三件（规格里有、原来没人认领）：

4. **令牌 30 天滑动续期**（故事 14）：剩余不足 7 天才在 `introspect` 里顺手续期，平时仍是主键纯读。
   实测把库里到期时间改成 3 天后，用一次令牌，`expires_at` 跟着推到 30 天后。
5. **登录的删旧行 + 写新行放进一个事务**：并发登录各删一次，会留下"有账号没令牌"的中间态。
6. **`/auth/password` 也查锁（423）**：规格局面表里列了这一条。查锁只读，不记失败次数——
   "改密码时输错旧密码"仍然不算在猜密码。
