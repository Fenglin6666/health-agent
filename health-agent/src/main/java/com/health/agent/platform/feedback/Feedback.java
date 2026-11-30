package com.health.agent.platform.feedback;

/**
 * 一条回答反馈，用 (tenantId, sessionId, turn, agent) 定位；rating 为 up/down/report。
 */
public record Feedback(
        String tenantId,
        String sessionId,
        int turn,
        String agent,
        String rating,
        String reason,
        String comment
) {
    public static final String UP = "up";
    public static final String DOWN = "down";
    public static final String REPORT = "report";

    public Feedback {
        agent = agent == null ? "" : agent;
        reason = reason == null ? "" : reason;
        comment = comment == null ? "" : (comment.length() <= 200 ? comment : comment.substring(0, 200));
    }

    public static boolean validRating(String rating) {
        return UP.equals(rating) || DOWN.equals(rating) || REPORT.equals(rating);
    }
}
