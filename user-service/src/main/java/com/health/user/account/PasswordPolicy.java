package com.health.user.account;

import com.health.user.api.ApiException;

/**
 * 密码强度：只要求长度，不要求大小写与符号的混合。
 *
 * <p>NIST SP 800-63B 不推荐复杂度规则——它把用户推向 "Password1!" 这种可预测的形态，
 * 真正有用的是长度与"别用泄露过的密码"。
 */
public final class PasswordPolicy {

    public static final int MIN_LENGTH = 8;

    private PasswordPolicy() {}

    /** @throws ApiException 400：太短 */
    public static void requireAcceptable(String raw) {
        if (raw == null || raw.length() < MIN_LENGTH) {
            throw ApiException.badRequest("密码至少 " + MIN_LENGTH + " 位");
        }
    }
}
