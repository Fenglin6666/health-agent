package com.health.agent.memory;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 事实账本：只追加，不修改，不删除；当前值由投影推导，可回溯。
 *
 * <p>数据库实现只给应用 INSERT + SELECT 权限。
 */
public interface FactLedger {

    /** 追加一条事实。返回写入的记录。 */
    Entry append(String userId, FactType type, String key, String value,
                 double confidence, String sourceMsgId, String recordedBy);

    /** 当前值（从投影读，O(1)）。 */
    Optional<Value> current(String userId, FactType type, String key);

    /** 某个事实的全部历史，按时间正序。 */
    List<Entry> history(String userId, FactType type, String key);

    /** 某个用户的全部当前事实，按类型分组。 */
    Map<FactType, List<Value>> snapshot(String userId);

    /** 账本总条数（不是去重后的条数）。监控与运维用。 */
    long size();

    /**
     * 清空某用户的全部事实与投影，返回删除的账本条数；"只追加"的唯一例外，仅限用户显式触发。
     *
     * @param userId 用户 id
     * @return 删除的账本条数
     */
    int clear(String userId);

    /** 每个事实的统计：记录次数、首次/最近时间、最近一条证据；档案页用，避免 N+1。 */
    List<Stat> stats(String userId);

    record Stat(
            FactType type,
            String key,
            int records,
            Instant firstSeen,
            Instant lastSeen,
            String latestEvidence
    ) {}

    /** 账本条目。 */
    record Entry(
            long id,
            String userId,
            FactType type,
            String key,
            String value,
            double confidence,
            String sourceMsgId,
            Long supersedes,
            Instant recordedAt,
            String recordedBy
    ) {}

    /** 投影：由账本推导出的当前值。 */
    record Value(
            FactType type,
            String key,
            String value,
            long version,
            Instant updatedAt
    ) {}
}
