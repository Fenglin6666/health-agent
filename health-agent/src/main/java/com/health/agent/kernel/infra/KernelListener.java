package com.health.agent.kernel.infra;

import com.health.agent.kernel.api.Decision;

/**
 * 内核步骤回调；把"这一步做了什么"抛给外层记录，内核自己不认识存储。
 */
public interface KernelListener {

    /** 一次模型调用结束、决策已解析。 */
    void onStep(String agent, int step, Decision decision, long elapsedMs);

    /**
     * 工具执行开始，参数校验通过、即将真正调用时触发。
     */
    void onToolStart(String agent, String toolName, java.util.Map<String, Object> args);

    /** 一次工具执行结束（含失败）。 */
    void onToolEnd(String agent, ToolResult result);

    KernelListener NOOP = new KernelListener() {
        @Override
        public void onStep(String agent, int step, Decision decision, long elapsedMs) { }

        @Override
        public void onToolStart(String agent, String toolName, java.util.Map<String, Object> args) { }

        public void onToolEnd(String agent, ToolResult result) { }
    };
}
