package com.health.agent.platform.feedback;

/**
 * 反馈存储端口：只有写和计数，按用户查询反馈属于 ops 侧，不在此依赖里。
 */
public interface FeedbackRepository {

    /** 同一 (tenant, session, turn, agent) 覆盖旧值。 */
    void upsert(Feedback feedback);

    long count();
}
