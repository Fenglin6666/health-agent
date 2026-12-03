package com.health.user.auth;

import java.util.Optional;

/**
 * 令牌存取。
 */
public interface TokenRepository {

    /**
     * 一个账号只留一行：先删旧行再写新行，"新登录取代旧设备"就落在这一步。
     */
    void replaceForAccount(Token token);

    Optional<Token> findByHash(String tokenHash);

    /** 删掉这个账号的令牌；退出登录、改密码、重设密码都靠它。 */
    void deleteForAccount(String accountId);

    /** 续期：只有剩余有效期不足 7 天才调用，平时 introspect 仍是纯读。 */
    void extend(String tokenHash, java.time.Instant expiresAt);
}
