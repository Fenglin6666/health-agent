package com.health.user.auth;

/**
 * 验证码用途。注册与重设密码各用各的码，互不顶替。
 */
public enum CodePurpose {
    REGISTER,
    RESET;

    /** 请求体里的字符串形态（小写）；不认识就返回 null，由接口层回 400。 */
    public static CodePurpose parse(String wire) {
        if (wire == null) {
            return null;
        }
        return switch (wire.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "register" -> REGISTER;
            case "reset" -> RESET;
            default -> null;
        };
    }

    public String wireName() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
