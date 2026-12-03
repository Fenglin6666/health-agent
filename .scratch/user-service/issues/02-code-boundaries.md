# 02: 验证码的四条边界

**What to build:** 验证码在真实使用中会被乱用——狂点重发、输错几十次、拿着过期码反复试。这一条把四种情况都挡住，并保证"注册一个已存在的邮箱"时不泄露谁注册过。

**Blocked by:** 01

**Status:** resolved

Gitee: #IL00LI

- [x] 同一邮箱 60 秒内重发返回 429 —— `VerificationCodeLimitTest.resendingWithinSixtySecondsIsRejected`；curl 实测也是 429
- [x] 同一邮箱每小时第 6 封返回 429 —— `sixthCodeWithinAnHourIsRejected`
- [x] 5 分钟后验证码失效，返回明确文案（不是笼统的 400）—— `expiredCodeSaysItExpiredRatherThanJustFailing`，文案「验证码已过期，请重新获取」
- [x] 同一码输错 5 次即作废，第 6 次必须重新获取 —— `fiveWrongGuessesBurnTheCodeEvenIfTheSixthIsCorrect`
- [x] 用过的码不能再用（一次性）—— `RegisterFlowTest.codeCannotBeUsedTwice`
- [x] 已存在邮箱发起注册时，**响应体与「邮箱不存在」时逐字节一致**（用断言比，不是用注释声明），且该邮箱真的收到一封「你已经有账号，去登录」
      —— `registrationForATakenEmailLooksExactlyLikeAFreshOne` 断言 `getBody()` 相等 + 邮件类型是 `ACCOUNT_EXISTS`

## Comments

2026-12-03：一个决定需要记住——**每一封发出去的信都写一行 `verification_code`**，包括「你已经有账号」那封
（写入时即标已用，永远核销不到）。不记账的话，同一个邮箱连发两次「第二次会不会被挡」就能反推出它有没有注册过。
`reset` 给没注册的邮箱不发信，但同样记一行，理由相同。

配套：`attempts` 列在 `schema.sql` 里用一段可重复执行的 `ALTER` 补，旧库不用手工改。

复查改了一处：一开始"没发出可用码的那两个分支"写成即标已用的行——结果核销时会因为
"没有可用码"回「验证码无效」，而对没注册的邮箱回「验证码不正确」，**一句话就能试出谁注册过**。
现在每一封都写一行真正可用的码，寄不寄出去由分支决定（`aWrongCodeForATakenEmailLooksLikeAWrongCodeForAFreshOne` 守着）。
