package com.health.agent.kernel.domain;

import java.util.Optional;

/**
 * 记忆归属键，形如 {@code tenant:account:member}。拼这个键只经这里（ADR-0003）。
 */
public final class OwnerKey {

    /** 第三段固定值：现在一个账号只代表自己，没有"为谁"。 */
    public static final String SELF = "self";

    private OwnerKey() {
    }

    /**
     * 账号的记忆归属。
     *
     * @param tenantId  租户
     * @param accountId 账号，为空表示匿名
     * @return 匿名时为空——"匿名不落记忆"只在这里判（ADR-0009）
     */
    public static Optional<String> ofAccount(String tenantId, String accountId) {
        if (accountId == null || accountId.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(join(tenantId, accountId, SELF));
    }

    private static String join(String tenantId, String accountId, String memberId) {
        // 段内不允许冒号，否则三段会读成四段，"谁的"从此说不清
        if (hasColon(tenantId) || hasColon(accountId) || hasColon(memberId)) {
            throw new IllegalArgumentException("归属键的段内不允许冒号");
        }
        String tenant = tenantId == null || tenantId.isBlank() ? Session.DEFAULT_TENANT : tenantId;
        return tenant + ':' + accountId + ':' + memberId;
    }

    private static boolean hasColon(String segment) {
        return segment != null && segment.indexOf(':') >= 0;
    }
}
