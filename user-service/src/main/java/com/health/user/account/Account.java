package com.health.user.account;

/**
 * 一个账号。邮箱是登录标识，密码只存 bcrypt 哈希。
 */
public record Account(String id, String email, String passwordHash) {
}
