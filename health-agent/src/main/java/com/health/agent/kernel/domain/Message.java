package com.health.agent.kernel.domain;

/**
 * 会话消息；工具调用结果也作为消息进入历史，让模型下一轮自行纠错。
 */
public record Message(Role role, String content, String name) {

    // 刻意不提供 system() 工厂：系统提示词属于 AgentConfig，永远不进历史；
    // 否则交接后下一个 agent 会收到两条打架的系统提示，模型不报错只照更熟的那条办。
    public enum Role { SYSTEM, USER, ASSISTANT, TOOL }

    public static Message user(String text) {
        return new Message(Role.USER, text, null);
    }

    /**
     * @param agent 产生这条回答的 agent。存进 name 列，事后能回答
     *              "这句话是谁说的"——多 agent 交接之后，没有这个信息就没法复盘。
     */
    public static Message assistant(String text, String agent) {
        return new Message(Role.ASSISTANT, text, agent);
    }

    public static Message tool(String toolName, String result) {
        return new Message(Role.TOOL, result, toolName);
    }
}
