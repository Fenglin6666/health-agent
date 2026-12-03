package com.health.user;

import com.health.user.mail.MailGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 已经登录的人用旧密码换新密码：不用去收信，也不会被踢出去。
 *
 * <p>为什么不要验证码——手里就有密码，让本人去收信是多余的一步。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"ha.persistence.mode=memory", "ha.mail.mode=memory"})
@Import(TestClockConfig.class)
class ChangePasswordTest {

    private static final String PASSWORD = "old password";
    private static final String NEW_PASSWORD = "new password";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private MailGateway mail;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(rest, mail);
    }

    @Test
    void changingPasswordReturnsATokenThatWorksRightAway() {
        String email = "change@example.com";
        String oldToken = api.registerAndGetToken(email, PASSWORD);

        var changed = api.changePassword(oldToken, PASSWORD, NEW_PASSWORD);

        assertThat(changed.getStatusCode()).isEqualTo(HttpStatus.OK);
        String newToken = api.body(changed).get("token").asText();
        assertThat(newToken).isNotEqualTo(oldToken);
        // 改完不用重新登录：服务端已经给了新的
        assertThat(api.introspect(newToken).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(api.introspect(oldToken).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void theNewPasswordIsWhatLogsInAfterwards() {
        String email = "new-login@example.com";
        String token = api.registerAndGetToken(email, PASSWORD);

        api.changePassword(token, PASSWORD, NEW_PASSWORD);

        assertThat(api.login(email, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(api.login(email, NEW_PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void aWrongOldPasswordIsRejectedAndLeavesTheTokenAlone() {
        String email = "wrong-old@example.com";
        String token = api.registerAndGetToken(email, PASSWORD);

        for (int i = 0; i < 5; i++) {
            var rejected = api.changePassword(token, "not my password", NEW_PASSWORD);
            // 400 而不是 401：令牌本身是好的，错的只是表单里的一格。
            // 回 401 的话前端的统一出口会把它当成"令牌失效"，输错一个字就被登出
            assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(api.message(rejected)).contains("旧密码");
        }

        // 旧密码被踢回来之后令牌还活着，人继续待在页面上
        assertThat(api.introspect(token).getStatusCode()).isEqualTo(HttpStatus.OK);
        // 改密码时输错旧密码不是在猜密码，不该消耗登录的失败次数
        assertThat(api.login(email, PASSWORD).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void aShortNewPasswordIsRejected() {
        String email = "short-new@example.com";
        String token = api.registerAndGetToken(email, PASSWORD);

        var rejected = api.changePassword(token, PASSWORD, "1234567");

        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(api.message(rejected)).contains("8");
        // 拒绝之后旧的还能用：失败的修改不该产生副作用
        assertThat(api.introspect(token).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void changingPasswordNeedsAToken() {
        assertThat(api.changePassword(null, PASSWORD, NEW_PASSWORD).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(api.changePassword("hat_not-a-real-token", PASSWORD, NEW_PASSWORD).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void aLockedAccountCannotChangeItsPassword() {
        String email = "locked-change@example.com";
        String token = api.registerAndGetToken(email, PASSWORD);
        for (int i = 0; i < 5; i++) {
            api.login(email, "wrong-" + i);
        }

        // 锁住的是"这个账号用密码证明自己"这条路，改密码也是其中之一
        assertThat(api.changePassword(token, PASSWORD, NEW_PASSWORD).getStatusCode())
                .isEqualTo(HttpStatus.LOCKED);
    }

    @Test
    void thereIsNoLogoutAllEndpoint() {
        String token = api.registerAndGetToken("no-logout-all@example.com", PASSWORD);

        // 单设备下它和 logout 是同一个操作；留着这个端点会让人以为系统支持多令牌
        assertThat(api.post("/auth/logout-all", java.util.Map.of(), token).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
    }
}
