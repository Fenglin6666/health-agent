package com.health.agent.platform.persistence;

/**
 * 会话列表里的一行。
 *
 * <p>只带列表需要的最小信息：不返回全部消息，避免列表接口变成"批量拉历史"。
 * 点进某个会话时再走 {@code GET /sessions/{id}/timeline}。
 */
public record SessionSummary(
        String id,
        int turns,
        String preview,
        String updatedAt
) {
    /** 列表里的摘要长度。太长会把侧栏撑开，太短看不出是哪次对话。 */
    public static final int PREVIEW_MAX = 24;

    /**
     * MySQL DATETIME 字符串没有时区信息，而库里的 NOW() 是 UTC（服务器 time_zone=SYSTEM=UTC）。
     * 直接透给前端会差 8 小时——界面上 15:22 建的会话显示成 07:22。
     * 补上 Z 让前端按 UTC 解析、再转本地时区，比在 SQL 里转更可靠。
     */
    private static String isoUtc(String s) {
        // 1. 空值给空串，前端按"没有时间"处理，不用再判 null
        if (s == null || s.isBlank()) {
            return "";
        }
        // 2. 把 MySQL 的空格分隔换成 ISO 的 T，长度不足补毫秒
        String t = s.trim().replace(' ', 'T');
        if (t.length() == 19) {
            t = t + ".000";
        }
        // 3. 没有时区标记就补 Z 标明 UTC，否则前端按本地时区解析会差 8 小时
        return t.endsWith("Z") ? t : t + "Z";
    }

    public static SessionSummary of(String id, int turns, String firstUserText, String updatedAt) {
        // 1. 首条用户消息压成单行当预览，null 当空串
        String p = firstUserText == null ? "" : firstUserText.strip().replaceAll("\\s+", " ");
        // 2. 超长截断加省略号，太长会把侧栏撑开
        if (p.length() > PREVIEW_MAX) {
            p = p.substring(0, PREVIEW_MAX) + "…";
        }
        // 3. 时间统一转成 UTC 的 ISO 串再交给前端
        return new SessionSummary(id, turns, p, isoUtc(updatedAt));
    }
}
