package com.health.agent.memory;


import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/** 内存版矛盾存储。没有数据库时用，行为和 MySQL 版一致。 */
public class InMemoryContradictionStore implements ContradictionStore {

    private final AtomicLong seq = new AtomicLong();
    private final Map<Long, Contradiction> rows = new ConcurrentHashMap<>();

    @Override
    public Contradiction save(Contradiction contradiction) {
        // 1. 分配自增 id 后存进表里
        Contradiction stored = contradiction.withId(seq.incrementAndGet());
        rows.put(stored.id(), stored);
        // 2. 返回带 id 的记录，调用方要用它去 resolve
        return stored;
    }

    @Override
    public List<Contradiction> open(String owner) {
        return rows.values().stream()
                .filter(c -> c.owner().equals(owner) && c.status() == Contradiction.Status.OPEN)
                .sorted(Comparator.comparingLong(Contradiction::id).reversed())
                .toList();
    }

    @Override
    public List<Contradiction> list(String owner, int limit) {
        List<Contradiction> all = new ArrayList<>(rows.values().stream()
                .filter(c -> c.owner().equals(owner))
                .sorted(Comparator.comparingLong(Contradiction::id).reversed())
                .toList());
        return all.size() <= limit ? all : all.subList(0, limit);
    }

    @Override
    public Optional<Contradiction> find(long id, String owner) {
        // 1. 归属不符和不存在一样返回空，调用方统一按 404 处理
        return Optional.ofNullable(rows.get(id)).filter(c -> c.owner().equals(owner));
    }

    @Override
    public boolean resolve(long id, Contradiction.Status status) {
        // 1. 找不到就失败返回，不凭空造记录
        Contradiction c = rows.get(id);
        if (c == null) {
            return false;
        }
        // 2. 换成新状态并回报成功
        rows.put(id, c.withStatus(status));
        return true;
    }

    @Override
    public int clear(String owner) {
        // 1. 记下删前总数，好算实际删了几条
        int before = rows.size();
        // 2. 删掉该用户的全部记录并返回删除条数
        rows.values().removeIf(c -> c.owner().equals(owner));
        return before - rows.size();
    }

    @Override
    public long count() {
        return rows.size();
    }
}
