package com.health.agent.knowledge;

import com.health.agent.kernel.infra.Tool;
import com.health.agent.kernel.infra.ToolResult;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * 知识检索工具。Consult 等 agent 通过它查资料，而不是自己编。
 */
@Component
public class KnowledgeSearchTool implements Tool {

    private final KnowledgeClient client;

    public KnowledgeSearchTool(KnowledgeClient client) {
        this.client = client;
    }

    @Override
    public String name() {
        return "knowledge_search";
    }

    @Override
    public String description() {
        return "检索医学知识库（药品说明书、临床指南、科普），返回带出处的片段。回答任何涉及医学事实的问题前都应先调用。";
    }

    @Override
    public String paramsSchema() {
        return """
                {"type":"object",
                 "properties":{
                   "query":{"type":"string","description":"检索词，用医学术语，不要用口语"},
                   "top_k":{"type":"integer","description":"返回条数，默认 3，最多 5"}
                 },
                 "required":["query"]}
                """;
    }

    @Override
    public String check(Map<String, Object> args) {
        // 1. 只校验必填的 query，缺字段和空串都拦下
        Object query = args.get("query");
        if (query == null || String.valueOf(query).isBlank()) {
            return "query 不能为空";
        }
        return null;
    }

    @Override
    public ToolResult execute(Map<String, Object> args) {
        // 1. 先记开始时间，检索耗时要回给内核做统计
        long t0 = System.currentTimeMillis();
        String query = String.valueOf(args.get("query"));
        int topK = args.get("top_k") instanceof Number n ? Math.min(5, Math.max(1, n.intValue())) : 3;

        // 2. 查知识库，空结果要明确告诉模型没依据，别让它编
        List<KnowledgeClient.Hit> hits = client.search(query, topK);
        long elapsed = System.currentTimeMillis() - t0;

        if (hits.isEmpty()) {
            return ToolResult.ok(name(), "（未检索到相关资料，请如实说明没有依据，不要编造）", elapsed);
        }

        // 3. 逐条渲染成带编号和出处的片段，模型引用时要能对上号
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < hits.size(); i++) {
            var h = hits.get(i);
            sb.append("[").append(i + 1).append("] ").append(h.title()).append(drugLabel(h.otc())).append('\n');
            sb.append(h.snippet()).append('\n');
            if (!h.source().isBlank()) {
                sb.append("出处：").append(h.source()).append('\n');
            }
            sb.append('\n');
        }
        return ToolResult.ok(name(), sb.toString().trim(), elapsed);
    }

    /**
     * 把处方属性渲染给模型看。
     *
     * <p>模型对"中国境内某成分某剂型是否非处方"的记忆极不可靠（同成分不同剂型可能一个 Rx 一个 OTC），
     * 这个字段只能来自知识库。处方药推荐时要据此加"需医师处方"。
     */
    private static String drugLabel(Boolean otc) {
        // 1. 没标注就什么都不加，不替知识库猜是处方还是非处方
        if (otc == null) {
            return "";
        }
        // 2. 处方药必须带"需医师处方"，标错用户会当成能自己买
        return otc ? " ｜非处方药（OTC）"
                : " ｜处方药（Rx，推荐时须注明需医师处方）";
    }
}
