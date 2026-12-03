package com.health.agent.platform.identity;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存版认人：单测与"不启 user-service"的本地调试用。
 */
public class InMemoryIdentityPort implements IdentityPort {

    private final Map<String, String> byToken = new ConcurrentHashMap<>();

    public InMemoryIdentityPort() {
    }

    public InMemoryIdentityPort(Map<String, String> byToken) {
        this.byToken.putAll(byToken);
    }

    @Override
    public Optional<String> accountId(String token) {
        return token == null ? Optional.empty() : Optional.ofNullable(byToken.get(token));
    }

    /** 发一枚令牌给某个账号。 */
    public void issue(String token, String accountId) {
        byToken.put(token, accountId);
    }

    /** 让一枚令牌失效，模拟"在别处登录挤掉了这台设备"。 */
    public void revoke(String token) {
        byToken.remove(token);
    }
}
