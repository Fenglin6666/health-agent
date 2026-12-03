package com.health.user.account;

import java.util.Optional;

/**
 * 收货信息存取。一账号一条，保存即覆盖。
 */
public interface AddressRepository {

    Optional<Address> findByAccount(String accountId);

    /** 覆盖写：同一个账号第二次保存不该多出一行。 */
    void save(Address address);
}
