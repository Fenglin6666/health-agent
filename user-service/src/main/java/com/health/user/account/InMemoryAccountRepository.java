package com.health.user.account;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存版账号表，只在 ha.persistence.mode=memory 与单测里用。
 */
public class InMemoryAccountRepository implements AccountRepository {

    private final Map<String, Account> byEmail = new ConcurrentHashMap<>();

    @Override
    public Optional<Account> findByEmail(String email) {
        return Optional.ofNullable(byEmail.get(email));
    }

    @Override
    public Optional<Account> findById(String id) {
        return byEmail.values().stream().filter(a -> a.id().equals(id)).findFirst();
    }

    @Override
    public boolean insert(Account account) {
        return byEmail.putIfAbsent(account.email(), account) == null;
    }

    @Override
    public void updatePassword(String id, String passwordHash) {
        byEmail.values().stream()
                .filter(a -> a.id().equals(id))
                .findFirst()
                .ifPresent(a -> byEmail.put(a.email(), new Account(a.id(), a.email(), passwordHash)));
    }
}
