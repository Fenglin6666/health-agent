package com.health.user.auth;

import com.health.user.api.ApiException;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;

/**
 * 内部接口：下游凭令牌问"这是哪个账号"。响应里刻意没有邮箱——多一个字段就多一个泄漏面。
 */
@RestController
@RequestMapping("/internal/auth")
public class InternalAuthController {

    private final TokenService tokens;

    public InternalAuthController(TokenService tokens) {
        this.tokens = tokens;
    }

    public record IntrospectRequest(String token) {
    }

    public record IntrospectResponse(String accountId, Instant expiresAt, boolean revoked) {
    }

    @PostMapping("/introspect")
    public IntrospectResponse introspect(@RequestBody IntrospectRequest req) {
        Token token = tokens.introspect(req.token())
                .orElseThrow(() -> ApiException.unauthorized("令牌无效或已过期"));
        // revoked 恒为 false：撤销即删行（ADR-0008），能查到的一定没被撤销。字段是接口契约的一部分
        return new IntrospectResponse(token.accountId(), token.expiresAt(), false);
    }
}
