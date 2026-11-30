package com.health.agent.platform.persistence;

import java.util.List;

/**
 * 轮次事件存储；写入失败只记日志不抛，实现方必须自己吞异常。
 */
public interface TurnEventStore {

    void append(TurnEvent event);

    /** 按 (turn, seq) 正序返回整个会话的事件流。 */
    List<TurnEvent> list(String sessionId);
}
