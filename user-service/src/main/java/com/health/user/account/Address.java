package com.health.user.account;

/**
 * 一个账号的收货信息。一账号一条，主键就是 accountId。
 *
 * <p>订单下单时会把它抄成快照，所以改这里不会改写历史订单寄到哪。
 */
public record Address(String accountId, String recipient, String phone, String region, String detail) {
}
