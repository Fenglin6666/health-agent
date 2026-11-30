package com.health.agent.platform.feedback;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 内存实现，给 mode=memory 本地调试用；重启即丢，不是生产降级方案。
 */
public class InMemoryFeedbackRepository implements FeedbackRepository {

    private final Map<String, Feedback> store = new LinkedHashMap<>();

    @Override
    public synchronized void upsert(Feedback f) {
        store.put(key(f), f);
    }

    @Override
    public synchronized long count() {
        return store.size();
    }

    private static String key(Feedback f) {
        return f.tenantId() + "|" + f.sessionId() + "|" + f.turn() + "|" + f.agent();
    }
}
