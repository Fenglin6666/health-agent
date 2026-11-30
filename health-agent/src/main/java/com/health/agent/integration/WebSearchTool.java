package com.health.agent.integration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.health.agent.kernel.infra.Tool;
import com.health.agent.kernel.infra.ToolResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 联网搜索（药品 Agent 专用）。知识库是快照，说明书修订、召回、集采都不会自动进库。
 *
 * <p>硬约束：输出里每条都附 URL，没有 URL 的结果直接丢弃——查不到来源的药品信息比没有更危险。
 * 没配 key 时明确告诉模型"联网不可用，不要凭记忆补"，不静默返回空：空结果会被当成"网上也查不到"。
 *
 * <p>接口契约按 Tavily 格式实现，换供应商只需改 {@code ha.search.endpoint} 和这里的解析。
 */
@Component
public class WebSearchTool implements Tool {

    private static final Logger log = LoggerFactory.getLogger(WebSearchTool.class);

    private final ObjectMapper mapper;
    private final String endpoint;
    private final String key;
    private final HttpClient http;

    public WebSearchTool(ObjectMapper mapper,
                         @Value("${ha.search.endpoint:https://api.tavily.com/search}") String endpoint,
                         @Value("${ha.search.key:}") String key) {
        // 1. 存下 mapper 和搜索配置，每次请求都要用
        this.mapper = mapper;
        this.endpoint = endpoint;
        this.key = key;
        // 2. 建带连接超时的 HTTP 客户端，搜索接口连不上要快速失败
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        // 3. 启动日志只说 key 有没有配，不打 key 本身
        log.info("web search ready: keyPresent={}", key != null && !key.isBlank());
    }

    @Override
    public String name() {
        return "web_search";
    }

    @Override
    public String description() {
        return "联网搜索药品相关信息（新说明书、召回、集采、上市情况）。每条结果都带来源链接。"
                + "只在本地药品库查不到、或需要确认「现在/国内」的时效信息时用。"
                + "返回结果里没有链接的一律不要引用。";
    }

    @Override
    public String paramsSchema() {
        return """
                {"type":"object",
                 "properties":{
                   "query":{"type":"string","description":"搜索词，尽量具体，如「布洛芬 说明书 修订 2026」"}
                 },
                 "required":["query"]}
                """;
    }

    @Override
    public String check(Map<String, Object> args) {
        Object q = args.get("query");
        return q == null || String.valueOf(q).isBlank() ? "query 不能为空" : null;
    }

    @Override
    public ToolResult execute(Map<String, Object> args) {
        // 1. 没配 key 要明确告诉模型联网不可用，静默返回空会被当成"网上也查不到"
        long t0 = System.currentTimeMillis();
        String query = String.valueOf(args.get("query")).trim();
        if (key == null || key.isBlank()) {
            return done(t0, "（联网搜索未配置，查不到实时信息。这一点要如实告诉用户，"
                    + "只能给知识库里已有的内容，不要凭记忆补药品的时效信息。）");
        }
        try {
            // 2. 请求失败和成功给不同措辞，模型据此决定能不能引用
            String body = post(query);
            return body == null
                    ? done(t0, "（联网搜索暂时不可用，按本地知识回答并说明这一点）")
                    : done(t0, render(body));
        } catch (Exception e) {
            // 3. 异常也只降级不抛出，工具失败不该中断整轮对话
            log.warn("web search failed: {}", e.toString());
            return done(t0, "（联网搜索失败：" + e.getClass().getSimpleName()
                    + "。按本地知识回答并说明这一点）");
        }
    }

    /** 发一次搜索请求。非 2xx 返回 null，由调用方决定怎么措辞。 */
    private String post(String query) throws Exception {
        // 1. 按 Tavily 契约拼请求体，字段固定
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("api_key", key);
        body.put("query", query);
        body.put("max_results", 5);
        body.put("search_depth", "basic");

        // 2. 12 秒超时，搜索比普通接口慢
        HttpRequest req = HttpRequest.newBuilder(URI.create(endpoint))
                .timeout(Duration.ofSeconds(12))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(
                        mapper.writeValueAsString(body), StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        // 3. 非 2xx 返回 null，不把错误页当成结果
        if (resp.statusCode() / 100 != 2) {
            log.warn("web search http {}: {}", resp.statusCode(), abbreviate(resp.body()));
            return null;
        }
        return resp.body();
    }

    private ToolResult done(long t0, String text) {
        return ToolResult.ok(name(), text, System.currentTimeMillis() - t0);
    }

    private String render(String raw) throws Exception {
        // 1. 解析结果数组，空数组直接给"没搜到"
        JsonNode root = mapper.readTree(raw);
        JsonNode results = root.path("results");
        if (!results.isArray() || results.isEmpty()) {
            return "（没有搜到结果）";
        }
        // 2. 逐条渲染，没有链接的直接丢——查不到出处的药品信息不该出现在回答里
        StringBuilder sb = new StringBuilder("【联网结果】\n");
        int n = 0;
        for (JsonNode r : results) {
            String url = r.path("url").asText("");
            if (url.isBlank()) {
                continue;
            }
            n++;
            sb.append(n).append(". ").append(r.path("title").asText("(无标题)")).append('\n');
            String content = r.path("content").asText("");
            if (!content.isBlank()) {
                sb.append("   ").append(abbreviate(content)).append('\n');
            }
            sb.append("   来源：").append(url).append('\n');
            if (n >= 4) {
                break;
            }
        }
        // 3. 一条都没留下就明说按无结果处理，别让模型以为搜到了
        if (n == 0) {
            return "（搜到了结果但没有一条带来源链接，按无结果处理）";
        }
        sb.append("（引用时请带上来源链接，不要改写来源里的数字）");
        return sb.toString().trim();
    }

    private static String abbreviate(String s) {
        String t = s == null ? "" : s.replaceAll("\\s+", " ").strip();
        return t.length() <= 200 ? t : t.substring(0, 200) + "…";
    }
}
