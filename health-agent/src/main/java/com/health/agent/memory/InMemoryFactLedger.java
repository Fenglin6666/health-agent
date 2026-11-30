package com.health.agent.memory;


import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 内存版账本，开发与测试用；生产实现见 {@link JdbcFactLedger}。
 *
 * <p>由 PersistenceConfig 决定装配哪个实现，故不加 {@code @Component}。
 */
public class InMemoryFactLedger implements FactLedger {

    private final AtomicLong seq = new AtomicLong();
    private final List<Entry> ledger = new CopyOnWriteArrayList<>();
    /** key: userId|type|key */
    private final Map<String, Value> projection = new ConcurrentHashMap<>();

    @Override
    public synchronized Entry append(String userId, FactType type, String key, String value,
                                     double confidence, String sourceMsgId, String recordedBy) {
        // 1. 取旧投影值，用来把新记录指向前一条的版本
        String composite = composite(userId, type, key);
        Value previous = projection.get(composite);

        // 2. 追加到账本并同步投影，两者同进同退
        Entry entry = new Entry(
                seq.incrementAndGet(),
                userId,
                type,
                key,
                value,
                confidence,
                sourceMsgId,
                previous == null ? null : previous.version(),
                Instant.now(),
                recordedBy
        );

        ledger.add(entry);
        projection.put(composite, new Value(type, key, value, entry.id(), entry.recordedAt()));
        // 3. 返回刚写入的记录，调用方要拿它的 id 和版本
        return entry;
    }

    @Override
    public Optional<Value> current(String userId, FactType type, String key) {
        return Optional.ofNullable(projection.get(composite(userId, type, key)));
    }

    @Override
    public List<Entry> history(String userId, FactType type, String key) {
        // 1. 按用户、类型、键筛出这条事实的全部历史
        List<Entry> out = new ArrayList<>();
        for (Entry e : ledger) {
            if (e.userId().equals(userId) && e.type() == type && e.key().equals(key)) {
                out.add(e);
            }
        }
        // 2. 保持插入顺序返回
        return out;
    }

    @Override
    public Map<FactType, List<Value>> snapshot(String userId) {
        // 1. 遍历投影，只留该用户的值并按类型分桶
        Map<FactType, List<Value>> out = new EnumMap<>(FactType.class);
        projection.forEach((composite, value) -> {
            if (composite.startsWith(userId + "|")) {
                out.computeIfAbsent(value.type(), k -> new ArrayList<>()).add(value);
            }
        });
        // 2. 返回当前快照
        return out;
    }

    /** 仅供测试与调试：账本总条数。 */
    public int ledgerSize() {
        return ledger.size();
    }

    @Override
    public synchronized int clear(String userId) {
        // 1. 先数出要删多少条，返回给调用方核对
        int before = (int) ledger.stream().filter(e -> e.userId().equals(userId)).count();
        // 2. 账本和投影一起删，漏一个就会留下孤儿
        ledger.removeIf(e -> e.userId().equals(userId));
        projection.keySet().removeIf(k -> k.startsWith(userId + "|"));
        // 3. 返回删掉的账本条数
        return before;
    }

    @Override
    public long size() {
        return ledger.size();
    }

    @Override
    public List<Stat> stats(String userId) {
        // 1. 逐条累加，同类型同键合并成一条统计
        Map<String, Stat> acc = new LinkedHashMap<>();
        for (Entry e : ledger) {
            if (!e.userId().equals(userId)) {
                continue;
            }
            String k = e.type().name() + "|" + e.key();
            Stat prev = acc.get(k);
            acc.put(k, new Stat(
                    e.type(),
                    e.key(),
                    prev == null ? 1 : prev.records() + 1,
                    prev == null ? e.recordedAt() : prev.firstSeen(),
                    e.recordedAt(),
                    e.sourceMsgId() == null ? "" : e.sourceMsgId()));
        }
        // 2. 输出按首次出现顺序，页面展示才稳定
        return new ArrayList<>(acc.values());
    }

    /** 校验投影与账本是否偏离，dreaming 定期调用。 */
    public Map<String, String> verify() {
        // 1. 先从账本重算一遍"应该是"的投影
        Map<String, Value> expected = new LinkedHashMap<>();
        for (Entry e : ledger) {
            expected.put(composite(e.userId(), e.type(), e.key()),
                    new Value(e.type(), e.key(), e.value(), e.id(), e.recordedAt()));
        }
        // 2. 再和实际投影比对，值不一致的记进漂移表
        Map<String, String> drift = new LinkedHashMap<>();
        expected.forEach((k, v) -> {
            Value actual = projection.get(k);
            if (actual == null || !actual.value().equals(v.value())) {
                drift.put(k, "expected=" + v.value() + " actual=" + (actual == null ? "null" : actual.value()));
            }
        });
        // 3. 返回漂移项，空表就说明一致
        return drift;
    }

    private static String composite(String userId, FactType type, String key) {
        return userId + "|" + type.name() + "|" + key;
    }
}
