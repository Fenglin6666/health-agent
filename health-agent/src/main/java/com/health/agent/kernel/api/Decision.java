package com.health.agent.kernel.api;

import java.util.List;
import java.util.Map;

/**
 * 内核决策：四选一，全部结构化，不解析自由文本。
 */
public sealed interface Decision
        permits Decision.ToolCall, Decision.Route, Decision.Handoff,
                Decision.Clarify, Decision.Answer {

    /** 调用工具。执行前必须过 check()。 */
    record ToolCall(String tool, Map<String, Object> args) implements Decision {
        public ToolCall {
            args = args == null ? Map.of() : Map.copyOf(args);
        }
    }

    /**
     * 路由到某个 execute，仅 Manager 配置会产出。
     */
    record Route(String target, String intent, double confidence,
                 String contextDigest, Map<String, Object> params,
                 List<Intent> remaining) implements Decision {
        public Route {
            // 只让 Manager 拆意图：它看得到整句全局；执行中的 agent 只见局部，拆出的诉求易与主诉求重复，补充诉求走 Handoff。
            params = params == null ? Map.of() : Map.copyOf(params);
            remaining = remaining == null ? List.of() : List.copyOf(remaining);
        }

        /** 兼容不拆意图的调用方。 */
        public Route(String target, String intent, double confidence,
                     String contextDigest, Map<String, Object> params) {
            this(target, intent, confidence, contextDigest, params, List.of());
        }
    }

    /** 一个待办诉求：交给谁、做什么。intent 会被写进交接原因，接手的人据此判断。 */
    record Intent(String target, String intent) {
        public Intent {
            target = target == null ? "" : target.trim();
            intent = intent == null ? "" : intent.trim();
        }
    }

    /**
     * 交接给另一个 agent 继续处理，与 Route 在编排层走同一条路径。
     */
    record Handoff(String target, String reason) implements Decision {}

    /**
     * 信息不足，反问一句；不是失败分支，是正常输出。
     */
    record Clarify(String question, List<String> options) implements Decision {
        public Clarify {
            options = options == null ? List.of() : List.copyOf(options);
        }

        /** 兼容不产生候选的调用方。 */
        public Clarify(String question) {
            this(question, List.of());
        }
    }

    /** 直接回答（闲聊、寒暄、超出能力范围）。 */
    record Answer(String text) implements Decision {}

    /** 供 prompt 使用的决策类型清单。 */
    static List<String> typeNames() {
        return List.of("TOOL", "ROUTE", "HANDOFF", "CLARIFY", "ANSWER");
    }
}
