package com.health.user.auth;

import java.util.Optional;

/**
 * 登录失败计数存取。
 *
 * <p>计数落库而不是放内存：服务要能水平扩，重启一次就把别人的锁清空等于没有锁。
 */
public interface LoginAttemptRepository {

    Optional<LoginAttempt> find(String email, String ip);

    void save(LoginAttempt attempt);

    void clear(String email, String ip);
}
