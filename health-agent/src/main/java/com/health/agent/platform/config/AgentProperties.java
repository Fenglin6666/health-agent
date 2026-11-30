package com.health.agent.platform.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Map;

/**
 * Agent 运行参数：历史窗口、单轮步数与时间预算。
 */
@ConfigurationProperties(prefix = "ha.agent")
public record AgentProperties(
        /** 每次调模型携带的历史消息条数（上下文窗口，不是轮次上限） */
        int historyWindow,
        /** 单轮任务的默认最大步数 */
        int defaultMaxSteps,
        /**
         * 单轮任务的时间预算，防死循环；它是护栏，不是延迟 SLA。
         */
        long deadlineMs,
        /** 按 target 覆盖步数，例如 manager: 1、doctor: 6 */
        Map<String, Integer> maxSteps,
        /**
         * 一轮对话的总步数上限（跨 agent 交接累计），与 maxSteps 分层：后者限单个 agent。
         */
        int turnMaxSteps
) {

    public AgentProperties {
        historyWindow = historyWindow <= 0 ? 20 : historyWindow;
        defaultMaxSteps = defaultMaxSteps <= 0 ? 4 : defaultMaxSteps;
        deadlineMs = deadlineMs <= 0 ? 15000 : deadlineMs;
        maxSteps = maxSteps == null ? Map.of() : Map.copyOf(maxSteps);
        turnMaxSteps = turnMaxSteps <= 0 ? 10 : turnMaxSteps;
    }

    public int maxStepsFor(String target) {
        Integer v = maxSteps.get(target);
        return v == null || v <= 0 ? defaultMaxSteps : v;
    }
}
