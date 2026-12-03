package com.health.user.auth;

import java.time.Instant;

/**
 * 一封发出去的信与它的码。只存哈希；consumedAt 非空即不可再用，attempts 是已猜错次数。
 *
 * <p>createdAt 是发信时刻，重发冷却与每小时上限都按它算——行不能删，删了就算不出频率。
 */
public record VerificationCode(
        Long id,
        String email,
        CodePurpose purpose,
        String codeHash,
        Instant createdAt,
        Instant expiresAt,
        Instant consumedAt,
        int attempts) {
}
