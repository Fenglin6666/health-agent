package com.health.agent.platform.persistence;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 内存实现。只在 ha.persistence.mode=memory 与单测里用。 */
public class InMemoryTurnEventStore implements TurnEventStore {

    private final Map<String, Map<String, TurnEvent>> data = new ConcurrentHashMap<>();

    @Override
    public void append(TurnEvent e) {
        data.computeIfAbsent(e.sessionId(), k -> new ConcurrentHashMap<>())
                .putIfAbsent(e.turn() + ":" + e.seq(), e);
    }

    @Override
    public List<TurnEvent> list(String sessionId) {
        // 1. 没有该会话直接给空列表，避免无谓地建空桶
        Map<String, TurnEvent> m = data.get(sessionId);
        if (m == null) {
            return List.of();
        }
        // 2. 按 turn、seq 排好序返回，和 MySQL 版的顺序口径一致
        return m.values().stream()
                .sorted(Comparator.comparingInt(TurnEvent::turn).thenComparingInt(TurnEvent::seq))
                .toList();
    }
}
