package com.health.user.auth;

import java.time.Instant;

/**
 * 一个 (邮箱, IP) 组合的连续密码失败记录。lockedUntil 非空且在将来，就是被锁住。
 */
public record LoginAttempt(String email, String ip, int failures, Instant lockedUntil) {
}
