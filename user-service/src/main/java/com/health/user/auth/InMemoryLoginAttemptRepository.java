package com.health.user.auth;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存版登录失败表，只在 ha.persistence.mode=memory 与单测里用。
 */
public class InMemoryLoginAttemptRepository implements LoginAttemptRepository {

    private final Map<String, LoginAttempt> rows = new ConcurrentHashMap<>();

    @Override
    public Optional<LoginAttempt> find(String email, String ip) {
        return Optional.ofNullable(rows.get(key(email, ip)));
    }

    @Override
    public void save(LoginAttempt attempt) {
        rows.put(key(attempt.email(), attempt.ip()), attempt);
    }

    @Override
    public void clear(String email, String ip) {
        rows.remove(key(email, ip));
    }

    private static String key(String email, String ip) {
        return email + "\u0000" + ip;
    }
}
