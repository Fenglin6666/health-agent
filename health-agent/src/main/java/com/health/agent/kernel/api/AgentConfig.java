package com.health.agent.kernel.api;

import java.util.List;

/**
 * 一次 Agent 运行的配置，全部来自 YAML / 资源文件，不硬编码。
 */
public record AgentConfig(
        String name,
        String systemPrompt,
        int maxSteps,
        long deadlineMs,
        String model,
        String outputTemplate,
        List<String> toolNames
) {
    public static final int DEFAULT_MAX_STEPS = 6;
    public static final long DEFAULT_DEADLINE_MS = 6000L;

    public AgentConfig {
        toolNames = toolNames == null ? List.of() : List.copyOf(toolNames);
    }

    public static AgentConfig of(String name, String systemPrompt, String model) {
        return new AgentConfig(name, systemPrompt, DEFAULT_MAX_STEPS, DEFAULT_DEADLINE_MS,
                model, "self", List.of());
    }

    public AgentConfig withTools(List<String> names) {
        return new AgentConfig(name, systemPrompt, maxSteps, deadlineMs, model, outputTemplate, names);
    }

    public AgentConfig withMaxSteps(int steps) {
        return new AgentConfig(name, systemPrompt, steps, deadlineMs, model, outputTemplate, toolNames);
    }

    public AgentConfig withDeadlineMs(long ms) {
        return new AgentConfig(name, systemPrompt, maxSteps, ms, model, outputTemplate, toolNames);
    }
}
