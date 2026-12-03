package com.health.user.auth;

/**
 * 从 {@code Authorization: Bearer xxx} 里取令牌。
 *
 * <p>只有这一个地方认这个头：散开写两处，早晚有一处忘了大小写或忘了去空白。
 */
public final class BearerToken {

    private static final String PREFIX = "Bearer ";

    private BearerToken() {}

    /** @return 没有头、格式不对、空值都返回 null，由调用方按"未登录"处理 */
    public static String extract(String authorizationHeader) {
        if (authorizationHeader == null) {
            return null;
        }
        String header = authorizationHeader.trim();
        if (header.length() <= PREFIX.length() || !header.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
            return null;
        }
        String value = header.substring(PREFIX.length()).trim();
        return value.isEmpty() ? null : value;
    }
}
