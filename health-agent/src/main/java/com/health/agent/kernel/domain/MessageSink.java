package com.health.agent.kernel.domain;

/**
 * 消息追加出口；domain 只依赖它，具体存储由实现方决定，实现方负责吞异常并记日志。
 */
@FunctionalInterface
public interface MessageSink {

    /**
     * @param turn 属于第几轮对话（从 1 开始），同轮工具结果与回答共用该值。
     */
    void append(String sessionId, int turn, int seq, Message message);

    /** 空实现：不持久化时用，省掉到处判空。 */
    MessageSink NOOP = (sessionId, turn, seq, message) -> { };
}
