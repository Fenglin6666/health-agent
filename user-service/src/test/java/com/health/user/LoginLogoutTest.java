package com.health.user;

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
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 登录、退出、旧令牌失效、连续输错锁定。
 *
 * <p>单设备的全部含义就在"再登录一次，前面那枚令牌就没了"。锁定则是让暴力猜密码没有收益。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"ha.persistence.mode=memory", "ha.mail.mode=memory"})
@Import(TestClockConfig.class)
class LoginLogoutTest {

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
    void loginReturnsATokenThatIntrospects() {
        String email = "login@example.com";
        api.registerAndGetToken(email, PASSWORD);

        ResponseEntity<String> loggedIn = api.login(email, PASSWORD);

        assertThat(loggedIn.getStatusCode()).isEqualTo(HttpStatus.OK);
        String token = api.body(loggedIn).get("token").asText();
        assertThat(token).startsWith("hat_");
        assertThat(api.introspect(token).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void loggingInAgainKillsThePreviousDevice() {
        String email = "second-device@example.com";
        String firstToken = api.registerAndGetToken(email, PASSWORD);

        String secondToken = api.body(api.login(email, PASSWORD)).get("token").asText();

        // 丢了手机的人靠这一条才敢说"旧设备立刻失效"
        assertThat(api.introspect(firstToken).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(api.introspect(secondToken).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void unknownEmailAndWrongPasswordAreIndistinguishable() {
        String email = "enumerate@example.com";
        api.registerAndGetToken(email, PASSWORD);

        ResponseEntity<String> wrongPassword = api.login(email, "not the password");
        ResponseEntity<String> unknownEmail = api.login("nobody-at-all@example.com", PASSWORD);

        assertThat(wrongPassword.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(unknownEmail.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        // 文案不同就等于告诉别人这个邮箱存不存在
        assertThat(wrongPassword.getBody()).isEqualTo(unknownEmail.getBody());
    }

    @Test
    void fiveWrongPasswordsLockTheAccountForFiveMinutes() {
        String email = "lockout@example.com";
        api.registerAndGetToken(email, PASSWORD);

        for (int i = 0; i < 5; i++) {
            assertThat(api.login(email, "wrong-" + i).getStatusCode())
                    .as("第 %d 次错应该只是 401", i + 1)
                    .isEqualTo(HttpStatus.UNAUTHORIZED);
        }

        // 第 6 次密码是对的，也必须在锁里
        assertThat(api.login(email, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.LOCKED);

        clock.advance(Duration.ofMinutes(5).plusSeconds(1));
        assertThat(api.login(email, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void aSuccessResetsTheFailureCount() {
        String email = "forgive@example.com";
        api.registerAndGetToken(email, PASSWORD);
        for (int i = 0; i < 4; i++) {
            api.login(email, "wrong-" + i);
        }

        assertThat(api.login(email, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);
        // 数到 4 之后成功一次就该归零，否则"偶尔手滑"会累积成锁
        for (int i = 0; i < 4; i++) {
            assertThat(api.login(email, "wrong-again-" + i).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        assertThat(api.login(email, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void logoutMakesTheCurrentTokenUseless() {
        String token = api.registerAndGetToken("logout@example.com", PASSWORD);

        assertThat(api.logout(token).getStatusCode()).isEqualTo(HttpStatus.OK);

        assertThat(api.introspect(token).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void logoutWithoutATokenIsUnauthorized() {
        assertThat(api.logout(null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(api.logout("hat_not-a-real-token").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void tokensExpireAfterThirtyDays() {
        String token = api.registerAndGetToken("expiry@example.com", PASSWORD);

        clock.advance(Duration.ofDays(30).plus(Duration.ofSeconds(1)));

        assertThat(api.introspect(token).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    /** 一直在用的人不该在第 31 天被踢出去：剩不到 7 天时用一次就顺延。 */
    @Test
    void usingATokenInItsLastWeekExtendsIt() {
        String token = api.registerAndGetToken("renew@example.com", PASSWORD);
        Instant before = expiresAtOf(token);
        clock.advance(Duration.ofDays(24));

        Instant after = expiresAtOf(token);

        assertThat(after).isAfter(before);
        // 续到"现在 + 30 天"，不是"原到期 + 30 天"——否则一直用的人能无限延长
        assertThat(after).isAfter(before.plus(Duration.ofDays(20)));
    }

    @Test
    void aTokenWithPlentyLeftIsNotRewritten() {
        String token = api.registerAndGetToken("no-renew@example.com", PASSWORD);

        Instant first = expiresAtOf(token);
        Instant second = expiresAtOf(token);

        // 还剩 30 天就写库，等于每次请求都 UPDATE 一次
        assertThat(second).isEqualTo(first);
    }

    private Instant expiresAtOf(String token) {
        return Instant.parse(api.body(api.introspect(token)).get("expiresAt").asText());
    }

    @Test
    void freshlyIssuedTokenIsNotAlreadyExpired() {
        String token = api.registerAndGetToken("fresh-token@example.com", PASSWORD);

        Instant expiresAt = Instant.parse(api.body(api.introspect(token)).get("expiresAt").asText());

        assertThat(expiresAt).isAfter(Instant.parse("2026-12-03T00:00:00Z"));
    }
}
