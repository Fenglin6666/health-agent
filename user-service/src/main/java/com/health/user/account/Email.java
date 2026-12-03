package com.health.user.account;

import java.util.Locale;

/**
 * 邮箱在库里的规范形态：去空白、转小写。查重与登录都先过这里，否则 A@x.com 与 a@x.com 是两个账号。
 */
public final class Email {

    private Email() {}

    public static String normalize(String email) {
        return email == null ? null : email.trim().toLowerCase(Locale.ROOT);
    }
}
