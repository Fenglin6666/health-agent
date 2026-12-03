package com.health.user;

import com.health.user.mail.InMemoryMailGateway;
import com.health.user.mail.MailGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 验证码的四条边界：重发太快、发得太多、放太久、试太多次。
 *
 * <p>这些边界不是防君子用的——没有它们，一个人的验证码可以被穷举，一个人的邮箱可以被刷爆。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"ha.persistence.mode=memory", "ha.mail.mode=memory"})
@Import(TestClockConfig.class)
class VerificationCodeLimitTest {

    private static final String PASSWORD = "long enough";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private MailGateway mail;

    @Autowired
    private TestClock clock;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(rest, mail);
    }

    @Test
    void resendingWithinSixtySecondsIsRejected() {
        String email = "cooldown@example.com";
        assertThat(api.sendCode(email, "register").getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> again = api.sendCode(email, "register");

        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(api.message(again)).contains("60");
    }

    @Test
    void resendingIsAllowedAgainAfterTheCooldown() {
        String email = "after-cooldown@example.com";
        api.sendCode(email, "register");
        clock.advance(Duration.ofSeconds(61));

        assertThat(api.sendCode(email, "register").getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void sixthCodeWithinAnHourIsRejected() {
        String email = "hourly@example.com";
        for (int i = 0; i < 5; i++) {
            assertThat(api.sendCode(email, "register").getStatusCode())
                    .as("第 %d 封应该发得出去", i + 1)
                    .isEqualTo(HttpStatus.OK);
            clock.advance(Duration.ofSeconds(61));
        }

        assertThat(api.sendCode(email, "register").getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
    }

    @Test
    void oneEmailsLimitDoesNotBlockAnothers() {
        String hog = "hog@example.com";
        for (int i = 0; i < 5; i++) {
            api.sendCode(hog, "register");
            clock.advance(Duration.ofSeconds(61));
        }

        assertThat(api.sendCode("neighbour@example.com", "register").getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void expiredCodeSaysItExpiredRatherThanJustFailing() {
        String email = "too-late@example.com";
        api.sendCode(email, "register");
        String code = api.codeFor(email);
        clock.advance(Duration.ofMinutes(5).plusSeconds(1));

        ResponseEntity<String> rejected = api.register(email, code, PASSWORD);

        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        // 说"过期"才能让人去重新获取；只说"无效"会让人反复输同一个码
        assertThat(api.message(rejected)).contains("过期");
    }

    @Test
    void wrongCodeSaysIncorrectRatherThanExpired() {
        String email = "typo@example.com";
        api.sendCode(email, "register");
        String wrong = wrongGuess(api.codeFor(email));

        ResponseEntity<String> rejected = api.register(email, wrong, PASSWORD);

        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(api.message(rejected)).contains("不正确");
    }

    @Test
    void fiveWrongGuessesBurnTheCodeEvenIfTheSixthIsCorrect() {
        String email = "brute@example.com";
        api.sendCode(email, "register");
        String code = api.codeFor(email);

        for (int i = 0; i < 5; i++) {
            assertThat(api.register(email, wrongGuess(code), PASSWORD).getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }

        // 码已作废：拿着正确的码也进不去，必须重新获取
        assertThat(api.register(email, code, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void aFreshCodeStartsWithACleanAttemptCount() {
        String email = "retry@example.com";
        api.sendCode(email, "register");
        String first = api.codeFor(email);
        for (int i = 0; i < 5; i++) {
            api.register(email, wrongGuess(first), PASSWORD);
        }

        clock.advance(Duration.ofSeconds(61));
        api.sendCode(email, "register");
        String second = api.codeFor(email);

        assertThat(api.register(email, second, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void aWrongCodeForATakenEmailLooksLikeAWrongCodeForAFreshOne() {
        String taken = "already-submitted@example.com";
        api.registerAndGetToken(taken, PASSWORD);
        clock.advance(Duration.ofSeconds(61));
        api.sendCode(taken, "register");
        api.sendCode("never-seen@example.com", "register");

        // 核销这一步也不能分叉：注册过的邮箱没有"可用码"，若因此回另一句话，一试就知道谁注册过
        assertThat(api.register(taken, "abcdef", PASSWORD).getBody())
                .isEqualTo(api.register("never-seen@example.com", "abcdef", PASSWORD).getBody());
    }

    @Test
    void registrationForATakenEmailLooksExactlyLikeAFreshOne() {
        String taken = "already@example.com";
        api.registerAndGetToken(taken, PASSWORD);
        // 过了冷却期再看第二封：否则两边都撞在 60 秒限制上，比的就不是"注册过没有"
        clock.advance(Duration.ofSeconds(61));
        api.clearMailbox();

        ResponseEntity<String> takenAgain = api.sendCode(taken, "register");
        ResponseEntity<String> fresh = api.sendCode("untouched@example.com", "register");

        // 防枚举：两个响应必须一模一样（连字节都得一样），否则一试就知道谁注册过
        assertThat(takenAgain.getStatusCode()).isEqualTo(fresh.getStatusCode());
        assertThat(takenAgain.getBody()).isEqualTo(fresh.getBody());
        // 但那个人确实收到了一封信，告诉他为什么没拿到码
        assertThat(api.lastMailTo(taken).kind()).isEqualTo(InMemoryMailGateway.SentMail.Kind.ACCOUNT_EXISTS);
        assertThat(api.lastMailTo(taken).body()).isEmpty();
    }

    @Test
    void resetRequestForAnUnknownEmailLooksExactlyLikeAKnownOne() {
        String known = "known@example.com";
        api.registerAndGetToken(known, PASSWORD);
        clock.advance(Duration.ofSeconds(61));

        ResponseEntity<String> forKnown = api.sendCode(known, "reset");
        ResponseEntity<String> forUnknown = api.sendCode("nobody@example.com", "reset");

        assertThat(forKnown.getBody()).isEqualTo(forUnknown.getBody());
        assertThat(forUnknown.getStatusCode()).isEqualTo(HttpStatus.OK);
        // 没这个账号就不发信，但响应对谁都一样——不然"没收到信"本身就是个信号
        assertThat(api.lastMailTo(known).kind()).isEqualTo(InMemoryMailGateway.SentMail.Kind.VERIFICATION_CODE);
    }

    /** 猜一个与真码不同的 6 位数字：真码是 000000 时用 111111，避免"猜错恰好猜对"。 */
    private static String wrongGuess(String code) {
        return "000000".equals(code) ? "111111" : "000000";
    }
}
