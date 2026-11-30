package com.health.agent.platform.api;

import com.health.agent.kernel.domain.Session;

/**
 * 租户解析：header 缺失时用默认租户，否则做格式校验。
 */
public final class TenantResolver {

    private TenantResolver() {
    }

    public static String resolve(String header) {
        // 1. header 可伪造，这里只做格式校验防注入，真正的身份校验等接入认证后再补
        if (header == null || header.isBlank()) {
            return Session.DEFAULT_TENANT;
        }
        // 2. 统一转小写并按字符集校验，不合法直接按坏请求拒绝
        String t = header.trim().toLowerCase();
        if (!t.matches("[a-z0-9_-]{1,32}")) {
            throw new ApiErrors.BadRequest("invalid tenant id");
        }
        return t;
    }
}
