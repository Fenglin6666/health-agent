package com.health.user;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.health.user.mail.InMemoryMailGateway;
import com.health.user.mail.MailGateway;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.client.JdkClientHttpRequestFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 打 HTTP 口的测试客户端。
 *
 * <p>所有用例都从这里走：换一个实现重写内部结构时，测试不该跟着改。顺带统一了两件容易漏的事——
 * 401 也要能拿到响应体（JDK 的 HttpURLConnection 会自作主张重试），以及验证码从内存发信箱里取。
 */
final class TestApi {

    private final TestRestTemplate rest;
    private final InMemoryMailGateway mail;
    private final ObjectMapper json = new ObjectMapper();

    TestApi(TestRestTemplate rest, MailGateway mail) {
        this.rest = rest;
        this.mail = (InMemoryMailGateway) mail;
        rest.getRestTemplate().setRequestFactory(new JdkClientHttpRequestFactory());
    }

    ResponseEntity<String> sendCode(String email, String purpose) {
        return post("/auth/code", Map.of("email", email, "purpose", purpose));
    }

    ResponseEntity<String> register(String email, String code, String password) {
        return post("/auth/register", Map.of("email", email, "code", code, "password", password));
    }

    ResponseEntity<String> login(String email, String password) {
        return post("/auth/login", Map.of("email", email, "password", password));
    }

    ResponseEntity<String> logout(String token) {
        return post("/auth/logout", Map.of(), token);
    }

    ResponseEntity<String> reset(String email, String code, String newPassword) {
        return post("/auth/reset", Map.of("email", email, "code", code, "newPassword", newPassword));
    }

    ResponseEntity<String> changePassword(String token, String oldPassword, String newPassword) {
        return post("/auth/password", Map.of("oldPassword", oldPassword, "newPassword", newPassword), token);
    }

    ResponseEntity<String> introspect(String token) {
        return post("/internal/auth/introspect", Map.of("token", token));
    }

    ResponseEntity<String> getAddress(String token) {
        return exchange(HttpMethod.GET, "/me/address", null, token);
    }

    ResponseEntity<String> putAddress(String token, Map<String, String> address) {
        return exchange(HttpMethod.PUT, "/me/address", address, token);
    }

    /** 注册一个新账号，返回令牌。多个用例要一个"已经登录的人"时用它。 */
    String registerAndGetToken(String email, String password) {
        assertThat(sendCode(email, "register").getStatusCode().is2xxSuccessful()).isTrue();
        ResponseEntity<String> registered = register(email, codeFor(email), password);
        assertThat(registered.getStatusCode().is2xxSuccessful())
                .as("注册失败: %s", registered.getBody())
                .isTrue();
        return body(registered).get("token").asText();
    }

    String codeFor(String email) {
        return mail.lastCodeFor(email).orElseThrow(() -> new AssertionError("没有收到验证码: " + email));
    }

    /** 最近一封发给该邮箱的信的类型，用来看"发的是码还是一封解释信"。 */
    InMemoryMailGateway.SentMail lastMailTo(String email) {
        return mail.all().stream()
                .filter(m -> m.email().equals(email))
                .reduce((first, second) -> second)
                .orElseThrow(() -> new AssertionError("没有发出任何邮件: " + email));
    }

    void clearMailbox() {
        mail.clear();
    }

    JsonNode body(ResponseEntity<String> res) {
        try {
            return json.readTree(res.getBody());
        } catch (Exception e) {
            throw new AssertionError("响应体不是 JSON: " + res.getBody(), e);
        }
    }

    String message(ResponseEntity<String> res) {
        return body(res).get("message").asText();
    }

    static List<String> fields(JsonNode node) {
        List<String> names = new ArrayList<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }

    ResponseEntity<String> post(String path, Object body) {
        return exchange(HttpMethod.POST, path, body, null);
    }

    ResponseEntity<String> post(String path, Object body, String token) {
        return exchange(HttpMethod.POST, path, body, token);
    }

    private ResponseEntity<String> exchange(HttpMethod method, String path, Object body, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        return rest.exchange(path, method, new HttpEntity<>(body, headers), String.class);
    }
}
