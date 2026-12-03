package com.health.user.auth;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;

/**
 * 内存版发信节流。只在 ha.persistence.mode=memory 与单测里用。
 *
 * <p>整个方法同步就是它的"单行锁"：内存里没有更细的粒度，也不需要。
 */
public class InMemoryMailThrottle implements MailThrottle {

    private record State(Instant lastSentAt, Instant windowStart, int sentInWindow) {
    }

    private final Map<String, State> rows = new HashMap<>();

    @Override
    public synchronized Gate tryAcquire(String email, Instant now, Rule rule) {
        State row = rows.get(email);

        // 1. 冷却没过：看最后一次发信的时刻
        boolean coolingDown = row != null && row.lastSentAt() != null
                && row.lastSentAt().isAfter(now.minus(rule.cooldown()));
        if (coolingDown) {
            return Gate.COOLDOWN;
        }

        // 2. 窗口还开着而且已经发满
        boolean windowOpen = row != null && row.windowStart() != null
                && row.windowStart().isAfter(now.minus(rule.window()));
        int sentInWindow = windowOpen ? row.sentInWindow() : 0;
        if (windowOpen && sentInWindow >= rule.limit()) {
            return Gate.HOURLY_LIMIT;
        }

        // 3. 放行，顺手记一笔：窗口过期就从这一刻重新算
        Instant windowStart = windowOpen ? row.windowStart() : now;
        rows.put(email, new State(now, windowStart, sentInWindow + 1));
        return Gate.ALLOWED;
    }
}
