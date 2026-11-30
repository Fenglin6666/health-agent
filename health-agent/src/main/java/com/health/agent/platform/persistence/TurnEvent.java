package com.health.agent.platform.persistence;

/**
 * 一轮对话里发生的一件事：路由、交接、工具调用与降级，detail 存 JSON。
 */
public record TurnEvent(
        String sessionId,
        int turn,
        int seq,
        String type,
        String agent,
        String detail,
        long elapsedMs
) {
    public static TurnEvent of(String sessionId, int turn, int seq, String type, String agent,
                               String detail, long elapsedMs) {
        return new TurnEvent(sessionId, turn, seq, type, agent, detail, elapsedMs);
    }
}
