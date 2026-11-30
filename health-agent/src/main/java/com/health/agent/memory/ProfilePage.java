package com.health.agent.memory;

import java.time.Instant;
import java.util.List;

/**
 * 档案页（representations 层）：只写当前结论与页间关系，不复制原文。
 */
public record ProfilePage(
        String key,
        String title,
        FactType type,
        List<Entry> entries,
        List<Link> links,
        Instant updatedAt
) {

    /** 页内条目。records 是这条事实被记录过多少次——重复提及本身就是重要性的信号。 */
    public record Entry(
            String key,
            String value,
            int records,
            Instant firstSeen,
            Instant lastSeen,
            String evidence
    ) {}

    public record Link(String targetKey, String targetTitle, String relation) {}
}
