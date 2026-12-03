package com.health.user.account;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 内存版地址表，只在 ha.persistence.mode=memory 与单测里用。
 */
public class InMemoryAddressRepository implements AddressRepository {

    private final Map<String, Address> rows = new ConcurrentHashMap<>();

    @Override
    public Optional<Address> findByAccount(String accountId) {
        return Optional.ofNullable(rows.get(accountId));
    }

    @Override
    public void save(Address address) {
        rows.put(address.accountId(), address);
    }
}
