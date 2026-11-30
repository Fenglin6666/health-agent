package com.health.agent.kernel.infra;

import java.util.Map;

/**
 * 工具协议；所有能力（知识检索、档案查询、地点）都实现它，check 必须先于 execute。
 */
public interface Tool {

    String name();

    String description();

    /** JSON Schema 字符串，用于告诉模型参数结构。 */
    String paramsSchema();

    /**
     * 执行前校验。
     *
     * @return null 表示通过；非 null 是给模型看的错误说明
     */
    default String check(Map<String, Object> args) {
        return null;
    }

    ToolResult execute(Map<String, Object> args);
}
