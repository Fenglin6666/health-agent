package com.health.agent.platform.identity;

import java.util.Optional;

/**
 * 认人。主服务只问一件事：这枚令牌是哪个账号。
 *
 * <p>令牌怎么签发、存哪里、能不能续期，都由 user-service 决定；这里不缓存、不解析。
 */
public interface IdentityPort {

    /**
     * @return 账号；令牌不被承认时返回空。认证服务连不上时抛 {@code ApiErrors.Unavailable}，不返回空
     */
    Optional<String> accountId(String token);
}
