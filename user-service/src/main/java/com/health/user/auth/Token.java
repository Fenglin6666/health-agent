package com.health.user.auth;

import java.time.Instant;

/**
 * 一枚有效令牌的落库形态。库里只有摘要，明文只在签发那一刻出现过。
 */
public record Token(String tokenHash, String accountId, Instant issuedAt, Instant expiresAt) {
}
