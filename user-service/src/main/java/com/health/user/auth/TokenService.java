package com.health.user.auth;

import com.health.user.api.ApiException;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Optional;

/**
 * 令牌签发与校验。令牌是不透明随机串，服务端查表认人（ADR-0008）。
 */
public class TokenService {

    public static final Duration TTL = Duration.ofDays(30);
    private static final int ENTROPY_BYTES = 32;
    /** 剩不到这么多天就顺手续期：只有快到期时才写库，平时 introspect 仍是主键纯读。 */
    static final Duration RENEW_WHEN_LESS_THAN = Duration.ofDays(7);
    private static final String EXPIRED_OR_UNKNOWN = "令牌无效或已过期";

    private final TokenRepository tokens;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    public TokenService(TokenRepository tokens, Clock clock) {
        this.tokens = tokens;
        this.clock = clock;
    }

    /**
     * 给账号签一枚新令牌，旧令牌在同一事务里被删掉。
     */
    public IssuedToken issue(String accountId) {
        byte[] entropy = new byte[ENTROPY_BYTES];
        random.nextBytes(entropy);
        String value = "hat_" + Base64.getUrlEncoder().withoutPadding().encodeToString(entropy);
        Instant now = clock.instant();
        Instant expiresAt = now.plus(TTL);
        tokens.replaceForAccount(new Token(Sha256.hex(value), accountId, now, expiresAt));
        return new IssuedToken(value, expiresAt);
    }

    /**
     * 认令牌。
     *
     * @return 未找到、已过期都返回空；撤销即删行，所以"找不到"就是"已失效"
     */
    public Optional<Token> introspect(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        Instant now = clock.instant();
        return tokens.findByHash(Sha256.hex(value))
                .filter(t -> t.expiresAt().isAfter(now))
                .map(t -> renewIfNearlyExpired(t, now));
    }

    /** 一直在用的人不该在第 31 天突然被踢出去。 */
    private Token renewIfNearlyExpired(Token token, Instant now) {
        if (Duration.between(now, token.expiresAt()).compareTo(RENEW_WHEN_LESS_THAN) >= 0) {
            return token;
        }
        Instant extended = now.plus(TTL);
        tokens.extend(token.tokenHash(), extended);
        return new Token(token.tokenHash(), token.accountId(), token.issuedAt(), extended);
    }

    /**
     * 认令牌并交出账号；调用方只关心"是谁"时用它。
     *
     * @throws com.health.user.api.ApiException 401：没有令牌、令牌假的、已过期
     */
    public String authenticate(String value) {
        return introspect(value)
                .map(Token::accountId)
                .orElseThrow(() -> ApiException.unauthorized(EXPIRED_OR_UNKNOWN));
    }

    /**
     * 撤销这枚令牌。
     *
     * @return 令牌本来就不存在（或已过期）时返回 false，由调用方决定回什么
     */
    public boolean revoke(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        return tokens.findByHash(Sha256.hex(value))
                .map(t -> {
                    tokens.deleteForAccount(t.accountId());
                    return true;
                })
                .orElse(false);
    }

    /** 一个账号的全部令牌立刻作废：改密码、重设密码都走这里。 */
    public void revokeAllFor(String accountId) {
        tokens.deleteForAccount(accountId);
    }

    /** 签发结果：明文只在此刻交给调用方一次。 */
    public record IssuedToken(String value, Instant expiresAt) {
    }
}
