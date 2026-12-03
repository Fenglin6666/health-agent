package com.health.user.auth;

import java.time.Instant;
import java.util.Optional;

/**
 * 验证码存取。一封发出去的信一行，用完不删——发信频率与猜错次数都要靠这些行算。
 */
public interface VerificationCodeRepository {

    /** 写入一行；id 由存储侧生成。 */
    void save(VerificationCode code);

    /** 该邮箱 + 用途下最近一条未消费的码。 */
    Optional<VerificationCode> findLatestUnconsumed(String email, CodePurpose purpose);

    /** 该邮箱从 since 起一共发过几封信（不分用途）。 */
    int countSentSince(String email, Instant since);

    void markConsumed(long id, Instant at);

    /** 记一次猜错；次数与是否作废分开写，因为阈值是业务规则、不是存储规则。 */
    void setAttempts(long id, int attempts);
}
