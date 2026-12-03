# 05: 修改密码

**What to build:** 已经登录的人，用旧密码换一个新密码，不用去收邮件。换完之后旧令牌作废、当场发一枚新的，所以用户不会被踢出去重登。

**Blocked by:** 03

**Status:** resolved

Gitee: #IL00LL

- [x] 带旧密码 + 新密码调用，返回 200 和一枚新令牌 —— `ChangePasswordTest.changingPasswordReturnsATokenThatWorksRightAway`
- [x] 换完之后**旧令牌立刻 401**，返回的新令牌可用 —— 同上
- [x] 旧密码错返回 401，且**不计入登录失败锁定**（他不是在试密码，他是在改密码）—— `aWrongOldPasswordIsUnauthorizedAndDoesNotLockLogin`
- [x] 新密码同样受 ≥ 8 位约束，短了返回 400 —— `aShortNewPasswordIsRejected`
- [x] 没有 `logout-all` 端点——单设备下它和 `logout` 是同一个操作 —— `thereIsNoLogoutAllEndpoint`（断言 404）

## Comments

2026-12-03：`PasswordPolicy` 收成一处（`account/PasswordPolicy`），注册、重设、改密码共用同一条 ≥8 位规则。
