package com.health.user.auth;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存版令牌表，只在 ha.persistence.mode=memory 与单测里用。
 */
public class InMemoryTokenRepository implements TokenRepository {

    private final Map<String, Token> byAccount = new ConcurrentHashMap<>();

    @Override
    public synchronized void replaceForAccount(Token token) {
        byAccount.put(token.accountId(), token);
    }

    @Override
    public synchronized void deleteForAccount(String accountId) {
        byAccount.remove(accountId);
    }

    @Override
    public Optional<Token> findByHash(String tokenHash) {
        return byAccount.values().stream()
                .filter(t -> t.tokenHash().equals(tokenHash))
                .findFirst();
    }
}
