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

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 忘了密码的人用邮箱验证码把账号拿回来。
 *
 * <p>这条路的全部意义是"不会永久失去账号和过去所有记忆"，所以重设之后旧密码旧令牌都得作废——
 * 密码若是因为泄露才改的，旧会话必须跟着死。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"ha.persistence.mode=memory", "ha.mail.mode=memory"})
@Import(TestClockConfig.class)
class ResetPasswordTest {

    private static final String PASSWORD = "old password";
    private static final String NEW_PASSWORD = "new password";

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
    void aResetCodeLetsMeBackIntoMyAccount() {
        String email = "forgot@example.com";
        api.registerAndGetToken(email, PASSWORD);
        clock.advance(Duration.ofSeconds(61));
        api.sendCode(email, "reset");

        ResponseEntity<String> reset = api.reset(email, api.codeFor(email), NEW_PASSWORD);

        assertThat(reset.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(api.login(email, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(api.login(email, NEW_PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void resettingKillsEveryTokenIssuedBefore() {
        String email = "leaked@example.com";
        String firstToken = api.registerAndGetToken(email, PASSWORD);
        String secondToken = api.body(api.login(email, PASSWORD)).get("token").asText();
        clock.advance(Duration.ofSeconds(61));
        api.sendCode(email, "reset");

        api.reset(email, api.codeFor(email), NEW_PASSWORD);

        // 改密码的动机通常是"别人可能知道了"，那两个会话都不该继续存在
        assertThat(api.introspect(firstToken).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(api.introspect(secondToken).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void aShortNewPasswordIsRejectedWithoutBurningTheCode() {
        String email = "weak-reset@example.com";
        api.registerAndGetToken(email, PASSWORD);
        clock.advance(Duration.ofSeconds(61));
        api.sendCode(email, "reset");
        String code = api.codeFor(email);

        ResponseEntity<String> rejected = api.reset(email, code, "1234567");

        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(api.message(rejected)).contains("8");
        // 码没被烧掉：改成一个够长的就能过
        assertThat(api.reset(email, code, NEW_PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void aBurnedResetCodeForcesAFreshOne() {
        String email = "burned@example.com";
        api.registerAndGetToken(email, PASSWORD);
        clock.advance(Duration.ofSeconds(61));
        api.sendCode(email, "reset");
        String code = api.codeFor(email);
        for (int i = 0; i < 5; i++) {
            api.reset(email, wrongGuess(code), NEW_PASSWORD);
        }

        assertThat(api.reset(email, code, NEW_PASSWORD).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void wrongResetCodesDoNotLockTheLoginPath() {
        String email = "separate-counters@example.com";
        api.registerAndGetToken(email, PASSWORD);
        clock.advance(Duration.ofSeconds(61));
        api.sendCode(email, "reset");
        String code = api.codeFor(email);

        for (int i = 0; i < 5; i++) {
            assertThat(api.reset(email, wrongGuess(code), NEW_PASSWORD).getStatusCode())
                    .isEqualTo(HttpStatus.BAD_REQUEST);
        }

        // 验证码错与密码错分开计数：否则一个忘了密码的人会把两条路一起锁死
        assertThat(api.login(email, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void resetForAnAddressWithNoAccountFailsAsAWrongCode() {
        // 请求阶段回 "sent" 但不发信；真来重设时没有码可用
        assertThat(api.sendCode("ghost@example.com", "reset").getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> rejected = api.reset("ghost@example.com", "123456", NEW_PASSWORD);

        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    private static String wrongGuess(String code) {
        return "000000".equals(code) ? "111111" : "000000";
    }
}
