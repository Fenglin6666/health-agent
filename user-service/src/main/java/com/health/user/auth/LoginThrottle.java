package com.health.user.auth;

import com.health.user.api.ApiException;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * 密码失败的计数与锁定：同一个邮箱在同一条网络里连错 5 次，锁 5 分钟。
 *
 * <p>按 (邮箱, IP) 计数而不是只按邮箱：只按邮箱，别人错几次就能把真正的用户挡在门外。
 */
public class LoginThrottle {

    static final int MAX_FAILURES = 5;
    static final Duration LOCK = Duration.ofMinutes(5);

    private final LoginAttemptRepository attempts;
    private final Clock clock;

    public LoginThrottle(LoginAttemptRepository attempts, Clock clock) {
        this.attempts = attempts;
        this.clock = clock;
    }

    /**
     * 在验密码之前先看锁。
     *
     * @throws ApiException 423：还在锁里
     */
    public void checkNotLocked(String email, String ip) {
        attempts.find(email, ip)
                .filter(a -> a.lockedUntil() != null && a.lockedUntil().isAfter(clock.instant()))
                .ifPresent(a -> {
                    throw ApiException.locked("密码错误次数过多，请 " + LOCK.toMinutes() + " 分钟后再试");
                });
    }

    /** 记一次密码错；到第 5 次就上锁。 */
    public void recordFailure(String email, String ip) {
        Instant now = clock.instant();
        LoginAttempt previous = attempts.find(email, ip).orElse(new LoginAttempt(email, ip, 0, null));
        // 上一轮锁已经过期：重新从 0 数，不然解了锁还差 4 次就又被关回去
        int failures = previous.lockedUntil() != null && !previous.lockedUntil().isAfter(now)
                ? 0 : previous.failures();
        failures++;
        Instant lockedUntil = failures >= MAX_FAILURES ? now.plus(LOCK) : null;
        attempts.save(new LoginAttempt(email, ip, failures, lockedUntil));
    }

    /** 登录成功清账：手滑几次不该攒成一把锁。 */
    public void clear(String email, String ip) {
        attempts.clear(email, ip);
    }
}
