package com.health.agent.kernel.infra;

import com.health.agent.kernel.api.Decision;
import com.health.agent.kernel.domain.Message;

import java.util.List;
import java.util.function.Consumer;

/**
 * 模型调用抽象；业务只依赖此接口，系统唯一的模型 API 出口，实现在 llm 包。
 */
public interface LlmClient {

    /** 结构化决策：返回 ToolCall / Route / Clarify / Answer 之一。 */
    Decision decide(LlmRequest request);

    /** 纯文本生成（非流式，用于离线整理、评测）。 */
    String generate(LlmRequest request);

    /** 流式生成，逐 token 回调。 */
    void generateStream(LlmRequest request, Consumer<String> onToken);

    record LlmRequest(
            String model,
            String systemPrompt,
            List<Message> messages,
            List<ToolRegistry.ToolSpec> tools,
            double temperature,
            int maxTokens,
            /**
             * 当轮附带图片（base64，无 data: 前缀），null 表示纯文本；刻意不进历史，避免 token 翻倍。
             */
            String imageBase64
    ) {
        public LlmRequest {
            messages = messages == null ? List.of() : List.copyOf(messages);
            tools = tools == null ? List.of() : List.copyOf(tools);
        }

        /** 纯文本请求。图片是少数情况，不该逼所有调用点都多传一个 null。 */
        public LlmRequest(String model, String systemPrompt, List<Message> messages,
                          List<ToolRegistry.ToolSpec> tools, double temperature, int maxTokens) {
            this(model, systemPrompt, messages, tools, temperature, maxTokens, null);
        }

        public static LlmRequest of(String model, String systemPrompt, List<Message> messages) {
            return new LlmRequest(model, systemPrompt, messages, List.of(), 0.2, 1024);
        }
    }
}
