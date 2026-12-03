package com.health.user.auth;

import com.health.user.account.AccountRepository;
import com.health.user.account.Email;
import com.health.user.api.ApiException;
import com.health.user.mail.MailGateway;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * 验证码的签发与核销：6 位数字、5 分钟、一次性，并挡住重发太快、发得太多、猜得太多。
 */
public class VerificationCodeService {

    static final Duration TTL = Duration.ofMinutes(5);
    /** 同一邮箱两次发信之间的最短间隔。 */
    static final Duration RESEND_COOLDOWN = Duration.ofSeconds(60);
    static final Duration HOURLY_WINDOW = Duration.ofHours(1);
    static final int HOURLY_LIMIT = 5;
    /** 一个码最多能被猜几次；到第 5 次就作废。 */
    static final int MAX_ATTEMPTS = 5;

    private static final String NO_LIVE_CODE = "验证码无效，请重新获取";
    private static final String EXPIRED = "验证码已过期，请重新获取";
    private static final String MISMATCH = "验证码不正确";

    private final VerificationCodeRepository codes;
    private final AccountRepository accounts;
    private final MailGateway mail;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public VerificationCodeService(VerificationCodeRepository codes, AccountRepository accounts,
                                   MailGateway mail, Clock clock) {
        this.codes = codes;
        this.accounts = accounts;
        this.mail = mail;
        this.clock = clock;
    }

    /**
     * 发一枚验证码。
     *
     * @throws ApiException 429：60 秒内重发、或一小时内已发满 5 封
     */
    public void send(String email, CodePurpose purpose) {
        String to = Email.normalize(email);
        Instant now = clock.instant();
        limitSending(to, now);

        boolean registered = accounts.findByEmail(to).isPresent();
        // 已注册的邮箱不发注册码，改发"你已经有账号"：既不泄露谁注册过，也不让人白等一封不会来的信
        if (purpose == CodePurpose.REGISTER && registered) {
            codes.save(sentButUnusable(to, purpose, now));
            mail.sendAccountExists(to);
            return;
        }
        // 重设密码给没注册的邮箱发码等于给空气写信；写一行但不发，是为了让"第二封会不会被挡"对谁都一样
        if (purpose == CodePurpose.RESET && !registered) {
            codes.save(sentButUnusable(to, purpose, now));
            return;
        }
        String code = String.format("%06d", random.nextInt(1_000_000));
        codes.save(new VerificationCode(null, to, purpose, Sha256.hex(code), now, now.plus(TTL), null, 0));
        mail.sendVerificationCode(to, code);
    }

    /**
     * 核销一枚验证码；不通过就抛 400，猜错满 5 次这个码作废。
     */
    public void consume(String email, CodePurpose purpose, String code) {
        String to = Email.normalize(email);
        Instant now = clock.instant();
        VerificationCode active = codes.findLatestUnconsumed(to, purpose)
                .orElseThrow(() -> ApiException.badRequest(NO_LIVE_CODE));
        if (!active.expiresAt().isAfter(now)) {
            throw ApiException.badRequest(EXPIRED);
        }
        if (code == null || !active.codeHash().equals(Sha256.hex(code))) {
            burnAttempt(active, now);
            throw ApiException.badRequest(MISMATCH);
        }
        codes.markConsumed(active.id(), now);
    }

    /** 猜错一次；满 5 次即作废，否则一个码就成了穷举 6 位数的入口。 */
    private void burnAttempt(VerificationCode active, Instant now) {
        int attempts = active.attempts() + 1;
        codes.setAttempts(active.id(), attempts);
        if (attempts >= MAX_ATTEMPTS) {
            codes.markConsumed(active.id(), now);
        }
    }

    private void limitSending(String email, Instant now) {
        if (codes.countSentSince(email, now.minus(RESEND_COOLDOWN)) > 0) {
            throw ApiException.tooManyRequests("验证码刚发过，请 " + RESEND_COOLDOWN.toSeconds() + " 秒后再试");
        }
        if (codes.countSentSince(email, now.minus(HOURLY_WINDOW)) >= HOURLY_LIMIT) {
            throw ApiException.tooManyRequests("这个邮箱一小时内已经发了 " + HOURLY_LIMIT + " 封，请稍后再试");
        }
    }

    /**
     * 一封信占掉一次频率额度，但没有可用码：写入时即标已用，所以永远核销不到它。
     * 不记账的话，"再发一次会不会被挡"就能反推出这个邮箱有没有注册。
     */
    private static VerificationCode sentButUnusable(String email, CodePurpose purpose, Instant now) {
        return new VerificationCode(null, email, purpose, Sha256.hex(UUID.randomUUID().toString()),
                now, now.plus(TTL), now, 0);
    }
}
