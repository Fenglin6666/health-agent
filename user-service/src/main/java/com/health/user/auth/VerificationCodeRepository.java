package com.health.user.auth;

import java.time.Instant;
import java.util.Optional;

/**
 * 验证码存取。一封发出去的信一行，用完不删——猜错次数要靠这些行算。
 *
 * <p>发信频率不在这里：那是 {@link MailThrottle} 的事，因为它要的是"锁一行再算"，
 * 用这些行去数永远差一个并发窗口。
 */
public interface VerificationCodeRepository {

    /** 写入一行；id 由存储侧生成。 */
    void save(VerificationCode code);

    /** 该邮箱 + 用途下最近一条未消费的码。 */
    Optional<VerificationCode> findLatestUnconsumed(String email, CodePurpose purpose);

    void markConsumed(long id, Instant at);

    /** 记下这个码已被猜错的次数。 */
    void setAttempts(long id, int attempts);
}
