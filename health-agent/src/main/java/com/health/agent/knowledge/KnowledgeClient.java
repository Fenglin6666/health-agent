package com.health.agent.knowledge;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 知识服务客户端。全系统唯一允许发 HTTP 到 Python 服务的出口。
 *
 * <p>降级策略：服务不可用时返回空结果，不抛异常。知识检索失败不该让整个对话崩掉——
 * 模型会在没有依据的情况下作答，Safety 会标注"无出处"。
 */
@Component
public class KnowledgeClient {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeClient.class);

    private final HttpClient http;
    private final ObjectMapper mapper;
    private final String baseUrl;

    public KnowledgeClient(ObjectMapper mapper,
                           @Value("${knowledge.base-url:http://localhost:8001}") String baseUrl) {
        // 1. 存 mapper；baseUrl 去掉尾部斜杠，拼路径时不会出现双斜杠
        this.mapper = mapper;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
        // 2. 连接超时压到 500ms，知识服务连不上要快速失败，不能拖住对话
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(500))
                .build();
    }

    public List<Hit> search(String query, int topK) {
        String url = "%s/search?q=%s&top_k=%d".formatted(
                baseUrl, URLEncoder.encode(query, StandardCharsets.UTF_8), topK);
        return getJson(url).map(KnowledgeClient::toHits).orElse(List.of());
    }

    /**
     * 药品结构化字段。查不到时返回 empty——调用方必须如实说"没有资料"，不能编。
     *
     * @param name 通用名，不带剂型和商品名
     * @return 处方属性 + 七项说明书字段
     */
    public Optional<Drug> drug(String name) {
        String url = "%s/drug?name=%s".formatted(
                baseUrl, URLEncoder.encode(name, StandardCharsets.UTF_8));
        return getJson(url)
                .filter(root -> root.path("found").asBoolean(false))
                .map(KnowledgeClient::toDrug);
    }

    /** 发一次 GET，任何失败都返回 empty——知识服务挂了不该让整轮对话崩掉。 */
    private Optional<JsonNode> getJson(String url) {
        try {
            // 1. 6 秒超时必须覆盖远程 embedding 的 P99，否则超时会被当成"没查到"
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(Duration.ofMillis(6000))
                    .GET()
                    .build();
            // 2. 4xx/5xx 只记 warn 并降级成 empty，模型会据此说明没有依据
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                log.warn("knowledge http {} for {}", response.statusCode(), url);
                return Optional.empty();
            }
            // 3. 正常响应解析成 JSON，字段取舍交给调用方
            return Optional.of(mapper.readTree(response.body()));
        } catch (IOException | InterruptedException e) {
            // 4. 中断恢复标记，其余只记 debug——检索失败是常态，不必吵
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            log.debug("knowledge unavailable: {}", e.getMessage());
            return Optional.empty();
        }
    }

    private static List<Hit> toHits(JsonNode root) {
        // 1. 逐条把 JSON 转成 Hit，字段缺失用空串，一条坏数据不该拖垮整页结果
        List<Hit> hits = new ArrayList<>();
        for (JsonNode node : root.path("hits")) {
            JsonNode otcNode = node.path("otc");
            hits.add(new Hit(
                    node.path("title").asText(""),
                    node.path("snippet").asText(""),
                    node.path("source").asText(""),
                    // 2. 只有明确布尔值才采信，null 表示非药品或未标注，调用方按非 OTC 处理
                    otcNode.isBoolean() ? otcNode.asBoolean() : null,
                    node.path("score").asDouble(0)
            ));
        }
        return hits;
    }

    private static Drug toDrug(JsonNode root) {
        return new Drug(
                root.path("name").asText(""),
                root.path("title").asText(""),
                root.path("source").asText(""),
                root.path("otc").asBoolean(false),
                root.path("indications").asText(""),
                root.path("adult_dosage").asText(""),
                root.path("contraindications").asText(""),
                root.path("adverse_reactions").asText(""),
                root.path("interactions").asText(""),
                root.path("duration").asText(""),
                root.path("stop_signs").asText(""));
    }

    /** @param otc True=非处方药，False=处方药，null=非药品或未标注。这个字段来自知识库，不是模型判断。 */
    public record Hit(String title, String snippet, String source, Boolean otc, double score) {}

    public record Drug(String name, String title, String source, boolean otc, String indications,
                       String dosage, String contraindications, String adverseReactions,
                       String interactions, String duration, String stopSigns) {}
}
