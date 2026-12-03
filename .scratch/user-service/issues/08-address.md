# 08: 收货地址

**What to build:** 登录后能存一份收货信息，下次不用重填；换地址改一处就行。这笔数据将来会被订单抄成快照，所以它得先存在、且只有一个。

**Blocked by:** 03

**Status:** resolved

Gitee: #IL00LO

- [x] 未登录访问返回 401 —— `AddressTest.withoutATokenNeitherReadNorWriteWorks`
- [x] 存一次、改一次、读回来四个字段与写入一致 —— `anAddressRoundTripsThroughSaveAndRead`
- [x] 同一账号只有一条：第二次保存是覆盖，不是新增一行 —— `savingASecondTimeOverwritesInsteadOfAddingARow`（主键就是 `account_id`）
- [x] 手机号**不出现在任何日志行里**（断言日志输出不包含它）—— `thePhoneNumberNeverReachesTheLog` 用 logback `ListAppender` 抓全过程；
      另外 curl 实测跑完整个注册+地址流程后，服务日志里 `13800001234` 出现 0 次
- [x] 空收货人、手机号长度不对返回 400 —— `aMissingRecipientOrABadPhoneNumberIsRejected`

## Comments

2026-12-03：还没存过地址时 GET 回 **404 而不是空对象**——前端据此区分「没填过」与「填了空的」。
这一条规格表里没写，记在这里；订单侧若要区分也照这个口径。
