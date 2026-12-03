package com.health.agent.platform.identity;

import com.health.agent.kernel.domain.Session;
import com.health.agent.platform.api.ApiErrors;

/**
 * 把请求头变成"这次是谁"。
 *
 * <p>身份只从 {@code Authorization: Bearer} 来。没有令牌和令牌不被承认都是 401——
 * 这个应用不提供匿名使用（ADR-0014），放行无令牌请求等于给登录墙留一个后门。
 */
public class RequestIdentity {

    private static final String PREFIX = "Bearer ";

    private final IdentityPort identities;

    public RequestIdentity(IdentityPort identities) {
        this.identities = identities;
    }

    /**
     * @throws ApiErrors.Unauthorized 没带令牌，或令牌不被承认
     */
    public Caller caller(String authorizationHeader) {
        String token = extract(authorizationHeader);
        if (token == null) {
            throw new ApiErrors.Unauthorized("请先登录");
        }
        String accountId = identities.accountId(token)
                .orElseThrow(() -> new ApiErrors.Unauthorized("令牌无效或已过期"));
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
    }
}
