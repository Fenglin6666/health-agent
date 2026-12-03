package com.health.user;

import com.fasterxml.jackson.databind.JsonNode;
import com.health.user.auth.Sha256;
import com.health.user.auth.TokenRepository;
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
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 注册这条路走到黑：发码 → 取码 → 注册换令牌 → 拿令牌问 introspect。
 *
 * <p>全部打 HTTP 口，不碰服务内部的调用顺序；验证码从内存发信箱里取。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"ha.persistence.mode=memory", "ha.mail.mode=memory"})
@Import(TestClockConfig.class)
class RegisterFlowTest {

    private static final String PASSWORD = "long enough";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private MailGateway mail;

    @Autowired
    private TestClock clock;

    @Autowired
    private TokenRepository tokens;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(rest, mail);
    }

    @Test
    void registerReturnsTokenThatIntrospectsWithoutEmail() {
        String email = "new@example.com";
        assertThat(api.sendCode(email, "register").getStatusCode()).isEqualTo(HttpStatus.OK);
        String code = api.codeFor(email);
        assertThat(code).matches("\\d{6}");

        ResponseEntity<String> registered = api.register(email, code, PASSWORD);
        assertThat(registered.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = api.body(registered);
        assertThat(TestApi.fields(body)).containsExactlyInAnyOrder("token", "expiresAt");
        String token = body.get("token").asText();
        assertThat(token).startsWith("hat_");

        ResponseEntity<String> introspected = api.introspect(token);
        assertThat(introspected.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode who = api.body(introspected);
        assertThat(TestApi.fields(who)).containsExactlyInAnyOrder("accountId", "expiresAt", "revoked");
        assertThat(who.get("accountId").asText()).isNotBlank();
        assertThat(who.get("revoked").asBoolean()).isFalse();
        // 下游不需要知道邮箱，多给一个字段就多一个泄漏面
        assertThat(introspected.getBody()).doesNotContain(email);
    }

    @Test
    void shortPasswordIsRejectedAndDoesNotBurnTheCode() {
        String email = "short@example.com";
        api.sendCode(email, "register");
        String code = api.codeFor(email);

        ResponseEntity<String> rejected = api.register(email, code, "1234567");
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(api.message(rejected)).contains("8");

        // 密码没通过校验不该消费验证码，否则用户改完密码还得再等一封信
        assertThat(api.register(email, code, "12345678").getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void wrongCodeIsRejected() {
        String email = "wrong-code@example.com";
        api.sendCode(email, "register");

        ResponseEntity<String> rejected = api.register(email, "000000", PASSWORD);
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(api.message(rejected)).contains("验证码");
    }

    @Test
    void codeCannotBeUsedTwice() {
        String email = "reuse@example.com";
        api.sendCode(email, "register");
        String code = api.codeFor(email);

        assertThat(api.register(email, code, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(api.register(email, code, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void codeExpiresAfterFiveMinutes() {
        String email = "expired@example.com";
        api.sendCode(email, "register");
        String code = api.codeFor(email);

        clock.advance(Duration.ofMinutes(5).plusSeconds(1));

        ResponseEntity<String> rejected = api.register(email, code, PASSWORD);
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(api.message(rejected)).contains("过期");
    }

    @Test
    void resetCodeCannotBeUsedToRegister() {
        String email = "purpose@example.com";
        api.registerAndGetToken(email, PASSWORD);
        clock.advance(Duration.ofSeconds(61));
        api.sendCode(email, "reset");
        String resetCode = api.codeFor(email);

        // 重设密码的码只换密码，不建账号：两种用途的码互不顶替
        assertThat(api.register(email, resetCode, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void onlyTheTokenHashIsStored() {
        String token = api.registerAndGetToken("hash@example.com", PASSWORD);

        assertThat(tokens.findByHash(Sha256.hex(token))).isPresent();
        // 拿明文当键查不到任何行：库里没有令牌明文
        assertThat(tokens.findByHash(token)).isEmpty();
    }

    @Test
    void unknownTokenIsUnauthorized() {
        ResponseEntity<String> rejected = api.introspect("hat_not-a-real-token");
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void registeredEmailGetsAnExplanationInsteadOfACode() {
        String taken = "taken@example.com";
        api.registerAndGetToken(taken, PASSWORD);
        // 真实的"又来要一次码"发生在冷却之后；不推进时钟，比的就是限流而不是防枚举
        clock.advance(Duration.ofSeconds(61));
        api.clearMailbox();

        ResponseEntity<String> again = api.sendCode(taken, "register");
        ResponseEntity<String> fresh = api.sendCode("fresh@example.com", "register");

        // 防枚举：两个响应必须一模一样（连字节都得一样），否则一试就知道谁注册过
        assertThat(again.getStatusCode()).isEqualTo(fresh.getStatusCode());
        assertThat(again.getBody()).isEqualTo(fresh.getBody());
        assertThat(api.lastMailTo(taken).kind()).isEqualTo(InMemoryMailGateway.SentMail.Kind.ACCOUNT_EXISTS);
    }

    @Test
    void malformedEmailIsRejected() {
        ResponseEntity<String> rejected = api.post("/auth/code", Map.of("email", "not-an-email", "purpose", "register"));
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void unknownPurposeIsRejected() {
        ResponseEntity<String> rejected = api.post("/auth/code",
                Map.of("email", "purpose2@example.com", "purpose", "whatever"));
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
