package com.health.agent.llm;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 模型接入配置，只放连接信息；前缀用 ha.llm 以隔离通用环境变量。
 */
@ConfigurationProperties(prefix = "ha.llm")
public record LlmProperties(
        String baseUrl,
        String apiKey,
        String modelManager,
        String modelExecute,
        int timeoutSeconds,
        int maxRetries,
        boolean offline,
        /** 调用 llm-gateway 时出示的内网令牌。直连模型时留空。 */
        String internalToken
) {
    public LlmProperties {
        // 前缀加 ha. 一层：避免 IDE/容器注入的通用 LLM_API_KEY 被 relaxed binding 静默覆盖配置。
        baseUrl = baseUrl == null || baseUrl.isBlank() ? "https://api.openai.com/v1" : baseUrl;
        modelManager = modelManager == null || modelManager.isBlank() ? "gpt-4o-mini" : modelManager;
        modelExecute = modelExecute == null || modelExecute.isBlank() ? "gpt-4o" : modelExecute;
        timeoutSeconds = timeoutSeconds <= 0 ? 30 : timeoutSeconds;
        maxRetries = maxRetries < 0 ? 1 : maxRetries;
        internalToken = internalToken == null ? "" : internalToken;
    }

    /**
     * 是否走离线桩，只有显式开启才为 true。
     */
    public boolean isOfflineEffective() {
        // 只认显式开关：曾按"无密钥即离线"判断，会让缺密钥的 core 静默走桩、日志无错。
        return offline;
    }
}
