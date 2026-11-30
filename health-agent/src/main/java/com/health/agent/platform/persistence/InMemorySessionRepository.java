package com.health.agent.platform.persistence;

import com.health.agent.kernel.domain.Message;
import com.health.agent.kernel.domain.Session;

import java.util.Optional;

/**
 * 内存实现：无持久化时使用，load 永远返回 empty，会话由 SessionStore 缓存持有。
 */
public class InMemorySessionRepository implements SessionRepository {

    @Override
    public void create(Session session) {
        // 无需持久化
    }

    @Override
    public Optional<Session> load(String id) {
        return Optional.empty();
    }

    @Override
    public void appendMessage(String sessionId, int turn, int seq, Message message) {
        // 无需持久化
    }

    @Override
    public void updateActiveAgent(String sessionId, String agent) {
        // 内存实现里 Session 对象本身就是状态，无需另存
    }

    @Override
    public long count() {
        return 0;
    }
}
