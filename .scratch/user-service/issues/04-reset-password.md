# 04: 找回密码

**What to build:** 没登录、忘了密码的人，用邮箱验证码把密码重设掉。重设之后，之前所有令牌作废——如果密码是因为泄露才改的，旧会话必须跟着死。

**Blocked by:** 02, 03

**Status:** resolved

Gitee: #IL00LK

- [x] 未登录状态下用邮箱验证码重设密码，返回 200 —— `ResetPasswordTest.aResetCodeLetsMeBackIntoMyAccount`
- [x] 重设后旧密码登不上、新密码登得上 —— 同上
- [x] 重设前签发的令牌全部 `introspect` 返回 401 —— `resettingKillsEveryTokenIssuedBefore`
- [x] 验证码的边界（过期、错 5 次作废、60 秒重发、每小时上限）与注册共用同一份实现，不另写一套
      —— 两边都走 `VerificationCodeService`，`aBurnedResetCodeForcesAFreshOne` 验的是同一套计数

## Comments

2026-12-03：`reset` 的「密码太短」先于核销验证码判断（`aShortNewPasswordIsRejectedWithoutBurningTheCode`）。
顺序反了的话，用户改一次密码要收两封信。
