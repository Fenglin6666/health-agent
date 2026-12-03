package com.health.user.account;

import java.util.Optional;

/**
 * 账号存取。
 */
public interface AccountRepository {

    Optional<Account> findByEmail(String email);

    Optional<Account> findById(String id);

    /**
     * 插入一个账号。
     *
     * @return 邮箱已被占用时返回 false，不抛异常——并发下靠唯一键这把锁，注册流程再决定怎么回话
     */
    boolean insert(Account account);

    /** 换密码哈希。改密码与重设密码都走这一步，调用方负责先作废旧令牌。 */
    void updatePassword(String id, String passwordHash);
}
