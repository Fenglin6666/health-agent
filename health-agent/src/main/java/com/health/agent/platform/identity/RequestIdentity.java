package com.health.agent.platform.identity;

import com.health.agent.kernel.domain.Session;
import com.health.agent.platform.api.ApiErrors;

/**
 * 把请求头变成"这次是谁"。
 *
 * <p>身份只从 {@code Authorization: Bearer} 来。没带令牌是匿名；带了但不被承认是 401——
 * 把它当匿名处理，等于让被踢掉的设备悄悄换了个身份继续用。
 */
public class RequestIdentity {

    /** 匿名调用者没有账号：空账号就是匿名，不是某个叫 local 的账号。 */
    public static final String ANONYMOUS = "";

    private static final String PREFIX = "Bearer ";

    private final IdentityPort identities;

    public RequestIdentity(IdentityPort identities) {
        this.identities = identities;
    }

    /**
     * @throws ApiErrors.Unauthorized 带了令牌但令牌不被承认
     */
    public Caller caller(String authorizationHeader) {
        String token = extract(authorizationHeader);
        if (token == null) {
            return Caller.anonymous();
        }
        String accountId = identities.accountId(token)
                .orElseThrow(() -> new ApiErrors.Unauthorized("令牌无效或已过期"));
        // 租户不再是客户端能决定的东西：账号就是它的租户段，匿名才落默认租户
        return new Caller(Session.DEFAULT_TENANT, accountId);
    }

    /** @return 没有头、格式不对、空值都返回 null */
    private static String extract(String header) {
        if (header == null) {
            return null;
        }
        String h = header.trim();
        if (h.length() <= PREFIX.length() || !h.regionMatches(true, 0, PREFIX, 0, PREFIX.length())) {
            return null;
        }
        String value = h.substring(PREFIX.length()).trim();
        return value.isEmpty() ? null : value;
    }

    /** 这次请求的归属。租户随身份走，不随请求头走。 */
    public record Caller(String tenantId, String userId) {

        public static Caller anonymous() {
            return new Caller(Session.DEFAULT_TENANT, ANONYMOUS);
        }
    }
}
