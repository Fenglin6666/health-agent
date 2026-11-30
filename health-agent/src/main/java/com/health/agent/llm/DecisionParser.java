package com.health.agent.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.health.agent.kernel.api.Decision;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 把模型返回的 JSON 转成 {@link Decision}。
 *
 * <p>只认 JSON，不解析自由文本；字段缺失用安全默认值，不抛异常；无法识别时降级为 Answer 保证链路不断。
 * 协议标记除外——它不是回答，是没走通的工具调用，必须重生成。
 */
public final class DecisionParser {

    private static final Logger log = LoggerFactory.getLogger(DecisionParser.class);

    private final ObjectMapper mapper;

    public DecisionParser(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    public Decision parse(String rawContent) {
        // 1. 空响应不等于报错，交回内核流式重生成（模型看完工具结果偶尔什么都不说）
        if (rawContent == null || rawContent.isBlank()) {
            return new Decision.Answer(null);
        }
        // 2. 协议标记是没走通的工具调用，重发大概率还吐标记，同样当空回答
        if (ProtocolMarkup.present(rawContent)) {
            log.warn("protocol markup leaked into decision content, length={}", rawContent.length());
            return new Decision.Answer(null);
        }
        // 3. 正常情况先剥掉代码块再解析，格式不合约定就整段当纯文本回答，链路不断
        try {
            return decisionOf(mapper.readTree(extractJson(rawContent)), rawContent);
        } catch (Exception e) {
            return new Decision.Answer(rawContent);
        }
    }

    private Decision decisionOf(JsonNode node, String rawContent) {
        // 1. 决策类型大小写都可能，统一转大写再分派
        String type = node.path("decision").asText("").toUpperCase();
        // 2. 每种类型只取自己需要的字段，缺字段用安全默认值，不让解析失败
        return switch (type) {
            case "TOOL" -> new Decision.ToolCall(
                    node.path("tool").asText(),
                    toMap(node.path("args")));
            case "ROUTE" -> new Decision.Route(
                    node.path("target").asText(),
                    node.path("intent").asText(""),
                    node.path("confidence").asDouble(0.0),
                    node.path("context_digest").asText(""),
                    toMap(node.path("params")),
                    toIntents(node.path("remaining")));
            case "HANDOFF" -> new Decision.Handoff(
                    node.path("target").asText(""),
                    node.path("reason").asText(""));
            case "CLARIFY" -> new Decision.Clarify(
                    node.path("question").asText("能再说得具体一点吗？"),
                    options(node.path("options")));
            // 不带 text 的 ANSWER 表示"正文由内核流式生成"。不能退回 rawContent——那会把整段 JSON 发给用户
            case "ANSWER" -> {
                String text = node.path("text").asText("");
                yield new Decision.Answer(text.isBlank() ? null : text);
            }
            default -> new Decision.Answer(rawContent);
        };
    }

    /** 容忍 ```json 包裹和前后多余文字。 */
    private static String extractJson(String raw) {
        // 1. 先去首尾空白，再看有没有 ``` 围栏
        String s = raw.trim();
        int fence = s.indexOf("```");
        if (fence >= 0) {
            // 2. 有围栏就取第一对 ``` 之间的内容，围栏外的客套话一并丢掉
            int start = s.indexOf('\n', fence);
            int end = s.indexOf("```", start + 1);
            if (start > 0 && end > start) {
                return s.substring(start + 1, end).trim();
            }
        }
        // 3. 没有围栏就退一步，截第一个 { 到最后一个 } ——模型常在前言后语里包 JSON
        int l = s.indexOf('{');
        int r = s.lastIndexOf('}');
        return (l >= 0 && r > l) ? s.substring(l, r + 1) : s;
    }

    /** 追问候选：最多 4 条，超过 20 字的直接丢弃——宁可少给一个选项，也不要给一个不能用的。 */
    private List<String> options(JsonNode node) {
        // 1. 不是数组就没有候选，交给调用方走默认文案
        if (node == null || !node.isArray()) {
            return List.of();
        }
        // 2. 过滤空值和超 20 字的，凑够 4 条就停——选项太多用户点不过来
        List<String> out = new ArrayList<>();
        for (JsonNode n : node) {
            String t = n.asText("").trim();
            if (t.isEmpty() || t.length() > 20) {
                continue;
            }
            out.add(t);
            if (out.size() == 4) {
                break;
            }
        }
        return out;
    }

    private Map<String, Object> toMap(JsonNode node) {
        // 1. 不是对象就当没有参数，回空表而不是 null
        if (node == null || !node.isObject()) {
            return Map.of();
        }
        // 2. 值统一转成 Java 原生类型，后面工具参数要按这个用
        Map<String, Object> out = new HashMap<>();
        node.fields().forEachRemaining(e -> out.put(e.getKey(), mapper.convertValue(e.getValue(), Object.class)));
        return out;
    }

    /** 解析剩余诉求。容忍对象数组、字符串数组、单个对象三种写法——remaining 上模型不如 target 稳定。 */
    private List<Decision.Intent> toIntents(JsonNode node) {
        // 1. 缺失或 null 都当没有剩余诉求
        if (node == null || node.isMissingNode() || node.isNull()) {
            return List.of();
        }
        List<Decision.Intent> out = new ArrayList<>();
        // 2. 数组逐个解析，单个对象也接受——remaining 上模型写法不如 target 稳定
        if (node.isArray()) {
            for (JsonNode n : node) {
                Decision.Intent it = one(n);
                if (it != null) {
                    out.add(it);
                }
            }
        } else {
            Decision.Intent it = one(node);
            if (it != null) {
                out.add(it);
            }
        }
        // 3. 最多留 2 条，多了反而稀释路由判断
        return out.size() > 2 ? out.subList(0, 2) : out;
    }

    private Decision.Intent one(JsonNode n) {
        // 1. 空节点直接放弃，不产生半条诉求
        if (n == null) {
            return null;
        }
        // 2. 字符串写法当作只有 intent、没有 target
        if (n.isTextual()) {
            String s = n.asText().trim();
            return s.isEmpty() ? null : new Decision.Intent("", s);
        }
        // 3. 对象写法两个字段都取，都空说明这条没意义
        String target = n.path("target").asText("").trim();
        String intent = n.path("intent").asText(n.path("reason").asText("")).trim();
        if (target.isEmpty() && intent.isEmpty()) {
            return null;
        }
        return new Decision.Intent(target, intent);
    }
}
