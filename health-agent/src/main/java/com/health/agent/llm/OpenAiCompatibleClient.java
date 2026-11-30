package com.health.agent.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.health.agent.kernel.api.Decision;
import com.health.agent.kernel.domain.Message;
import com.health.agent.kernel.infra.LlmClient;
import com.health.agent.kernel.infra.ToolRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * OpenAI 兼容协议的模型接入实现。
 *
 * <p>自写而不是用框架：这层本质是 HTTP + SSE + JSON 校验，框架的抽象会挡住 token 计数和延迟归因。
 * 兼容任何提供 /chat/completions 的服务（OpenAI、DeepSeek、通义、智谱、vLLM、Ollama）。
 */
@Component
public class OpenAiCompatibleClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleClient.class);

    /**
     * 决策输出契约，按有没有工具分两版。
     *
     * <p>有工具的 agent 回答要展开成长文，塞进 JSON 的 text 字段会让首 token 慢一倍，所以它们的
     * ANSWER 只发信号，正文另起一次流式请求。两版不能合并——指令矛盾时模型不会追问，只挑熟悉的那条办。
     *
     * @param hasTools 该 agent 是否绑定了工具
     * @return 拼进 system prompt 的契约文本
     */
    private static String jsonContract(boolean hasTools) {
        String answerLine = hasTools
                ? "- 可以回答了：只输出 {\"decision\":\"ANSWER\"}，**不要带 text 字段**——正文会单独生成并流式输出\n"
                : "- 直接回答：{\"decision\":\"ANSWER\",\"text\":\"给用户看的完整回答\"}\n";
        return """
                【输出格式】严格输出一个 JSON 对象，不要 markdown 代码块，不要任何解释文字。
                - 调用工具：{"decision":"TOOL","tool":"工具名","args":{...}}
                - 需要反问：{"decision":"CLARIFY","question":"一句追问","options":["候选1","候选2"]}
                  options 是给用户点的候选回答：2-4 条，每条不超过 12 字，写成用户会直接说出口的短句
                  （如"不到一天""一到三天""超过一周"）。拿不准用户会怎么答时可以不写这个字段。
                """ + answerLine + """
                - 路由（仅 Manager）：{"decision":"ROUTE","target":"<目标名>","intent":"...","confidence":0.9,"context_digest":"...","params":{}}
                - 交接（执行 agent）：{"decision":"HANDOFF","target":"<目标名>","reason":"为什么交给对方"}
                  target 必须取系统提示里列出的目标之一，**不要自创、不要用简称**
                """;
    }

    /** 最后一条 user 消息。图片只挂它，避免历史里每条都带图。 */
    private static Message lastUser(LlmClient.LlmRequest request) {
        // 1. 从后往前扫，图片只挂最后一条用户消息，历史里不重复带
        for (int i = request.messages().size() - 1; i >= 0; i--) {
            Message m = request.messages().get(i);
            if (m.role() == Message.Role.USER) {
                return m;
            }
        }
        // 2. 一条用户消息都没有就返回 null，调用方据此跳过附图
        return null;
    }

    private final HttpClient http;
    private final ObjectMapper mapper;
    private final LlmProperties props;
    private final DecisionParser parser;

    public OpenAiCompatibleClient(ObjectMapper mapper, LlmProperties props) {
        // 1. 存下 mapper 和配置，之后每次请求都从这里取
        this.mapper = mapper;
        this.props = props;
        // 2. 解析器和 HTTP 客户端一起建好，避免每次调用重复初始化
        this.parser = new DecisionParser(mapper);
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        // 3. 启动时把关键配置打进日志，配错时一眼能看出来
        log.info("llm client ready: baseUrl={} model={}/{} offline={} keyPresent={}",
                props.baseUrl(), props.modelManager(), props.modelExecute(),
                props.isOfflineEffective(), props.apiKey() != null && !props.apiKey().isBlank());
    }

    @Override
    public Decision decide(LlmRequest request) {
        // 1. 没配 key 就走离线逻辑，保证整条链路能跑通
        if (offline()) {
            return offlineDecision(request);
        }
        // 2. 模型偶发吐坏 JSON，重试比直接失败划算，每次失败都记下来
        RuntimeException last = null;
        for (int attempt = 0; attempt <= props.maxRetries(); attempt++) {
            try {
                String content = chat(request, true);
                return parser.parse(content);
            } catch (RuntimeException e) {
                last = e;
                log.warn("decide failed attempt={} reason={}", attempt, e.getMessage());
            }
        }
        // 3. 重试耗尽，把最后一次异常抛出去，别吞掉真实原因
        throw last == null ? new IllegalStateException("decide failed") : last;
    }

    @Override
    public String generate(LlmRequest request) {
        if (offline()) {
            return offlineText(request);
        }
        return chat(request, false);
    }

    @Override
    public void generateStream(LlmRequest request, Consumer<String> onToken) {
        // 1. 流式请求不要求 JSON，正文边收边推给前端
        HttpRequest httpRequest = buildRequest(request, false, true);
        try {
            // 2. 非 2xx 直接失败，不能当成空回答悄悄结束
            HttpResponse<Stream<String>> response = http.send(httpRequest, HttpResponse.BodyHandlers.ofLines());
            if (response.statusCode() >= 400) {
                throw new IllegalStateException("llm stream http " + response.statusCode());
            }
            // 3. 只认 data: 行，[DONE] 之前逐段回调，坏行交给 extractDelta 吞掉
            response.body()
                    .filter(line -> line.startsWith("data:"))
                    .map(line -> line.substring(5).trim())
                    .takeWhile(data -> !data.equals("[DONE]"))
                    .forEach(data -> {
                        String delta = extractDelta(data);
                        if (delta != null && !delta.isEmpty()) {
                            onToken.accept(delta);
                        }
                    });
        } catch (IOException | InterruptedException e) {
            // 4. 中断要恢复线程标记，否则线程池里的后续任务会一起挂
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("llm stream failed: " + e.getMessage(), e);
        }
    }

    private String chat(LlmRequest request, boolean jsonMode) {
        // 1. 非流式请求，decide 要拿到完整 JSON 才能解析
        HttpRequest httpRequest = buildRequest(request, jsonMode, false);
        try {
            // 2. 非 2xx 带上响应体抛出去，排查时能看到服务端到底说了什么
            HttpResponse<String> response = http.send(httpRequest, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() >= 400) {
                throw new IllegalStateException("llm http " + response.statusCode() + ": " + truncate(response.body()));
            }
            // 3. token 用量只打 debug，归因要留痕但不能污染正常日志
            JsonNode root = mapper.readTree(response.body());
            JsonNode usage = root.path("usage");
            if (!usage.isMissingNode()) {
                log.debug("llm usage prompt={} completion={} total={}",
                        usage.path("prompt_tokens").asInt(),
                        usage.path("completion_tokens").asInt(),
                        usage.path("total_tokens").asInt());
            }
            // 4. 只取第一条 choice 的正文，其余字段这层用不上
            return root.path("choices").path(0).path("message").path("content").asText("");
        } catch (IOException | InterruptedException e) {
            // 5. 中断恢复标记，网络异常统一包成运行时异常往上抛
            if (e instanceof InterruptedException) {
                Thread.currentThread().interrupt();
            }
            throw new IllegalStateException("llm call failed: " + e.getMessage(), e);
        }
    }

    private HttpRequest buildRequest(LlmRequest request, boolean jsonMode, boolean stream) {
        // 1. 先定模型和采样参数，流式再额外打开 stream
        ObjectNode body = mapper.createObjectNode();
        body.put("model", modelOf(request));
        body.put("temperature", request.temperature());
        body.put("max_tokens", request.maxTokens());
        if (stream) {
            body.put("stream", true);
        }

        // 2. system prompt 带上 JSON 契约和工具清单，缺了模型就不会按格式回
        ArrayNode messages = body.putArray("messages");
        String systemPrompt = systemPromptOf(request, jsonMode);
        if (systemPrompt != null && !systemPrompt.isBlank()) {
            messages.addObject().put("role", "system").put("content", systemPrompt);
        }
        // 3. 历史逐条转换，工具结果会被改写成 user 消息
        for (Message m : request.messages()) {
            appendMessage(messages, m, request);
        }

        // 4. JSON 模式最后加 response_format，部分服务靠它强制输出 JSON
        if (jsonMode) {
            body.putObject("response_format").put("type", "json_object");
        }
        return newHttpRequest(body);
    }

    private String modelOf(LlmRequest request) {
        return request.model() == null || request.model().isBlank()
                ? props.modelExecute()
                : request.model();
    }

    /** 拼 system prompt：json 契约 + 工具清单，都在这层注入，各 prompt 文件里不重复写。 */
    private String systemPromptOf(LlmRequest request, boolean jsonMode) {
        // 1. 调用方给的 prompt 是底稿，JSON 契约和工具清单都在这一层追加
        String base = request.systemPrompt();
        if (jsonMode) {
            // 2. json_object 模式要求正文里出现 "json" 字样，DeepSeek/OpenAI 都会校验
            base = (base == null || base.isBlank() ? "" : base + "\n\n")
                    + jsonContract(!request.tools().isEmpty());
        }
        // 3. 没有工具就到此为止，别让模型面对一份空清单
        if (request.tools().isEmpty()) {
            return base;
        }
        // 4. 工具清单走 prompt 而不是原生 tools 参数，避开各家 tool_call_id 配对差异
        return (base == null ? "" : base) + toolsBlock(request.tools());
    }

    private static String toolsBlock(List<ToolRegistry.ToolSpec> tools) {
        // 1. 标题单独起一行，模型更容易把下面的条目当成工具清单
        StringBuilder sb = new StringBuilder("\n\n【可用工具】\n");
        // 2. 每个工具给名字、用途和参数 schema，少一样模型就会瞎猜参数
        for (ToolRegistry.ToolSpec spec : tools) {
            sb.append("- ").append(spec.name()).append("：").append(spec.description())
                    .append("\n  参数 schema：").append(spec.paramsSchema()).append('\n');
        }
        // 3. 末尾再写一遍调用格式，长 prompt 里模型容易忘
        sb.append("调用方式：{\"decision\":\"TOOL\",\"tool\":\"工具名\",\"args\":{...}}");
        return sb.toString();
    }

    /** 追加一条历史消息。工具结果回填成 user 消息，绕开 tool role 的配对问题。 */
    private void appendMessage(ArrayNode messages, Message m, LlmRequest request) {
        // 1. 每条历史先建一个消息对象，下面按角色填内容
        ObjectNode node = messages.addObject();
        // 2. 工具结果改写成 user 消息，绕开 tool role 的配对校验
        if (m.role() == Message.Role.TOOL) {
            node.put("role", "user");
            node.put("content", "[工具 " + (m.name() == null ? "" : m.name()) + " 的输出]\n"
                    + (m.content() == null ? "" : m.content()));
            return;
        }
        // 3. 普通消息映射成协议里的角色名
        node.put("role", switch (m.role()) {
            case SYSTEM -> "system";
            case USER -> "user";
            case ASSISTANT -> "assistant";
            case TOOL -> "user";
        });
        // 4. 只有最后一条 user 消息带图，历史里重复挂图会白烧 token
        if (withImage(m, request)) {
            appendImageParts(node, m, request.imageBase64());
            return;
        }
        node.put("content", m.content() == null ? "" : m.content());
    }

    private static boolean withImage(Message m, LlmRequest request) {
        return request.imageBase64() != null && !request.imageBase64().isBlank()
                && m.role() == Message.Role.USER
                && m == lastUser(request);
    }

    /** 多模态格式是 content 数组，纯文本仍是字符串——两者不能混，接口会拒。 */
    private static void appendImageParts(ObjectNode node, Message m, String imageBase64) {
        // 1. 多模态必须用 content 数组，和纯文本的字符串形式不能混
        ArrayNode parts = node.putArray("content");
        // 2. 文本块先放、图片块在后，模型先读问题再看图
        parts.addObject().put("type", "text").put("text", m.content() == null ? "" : m.content());
        // 3. base64 直接内联，不必再暴露一个可访问的公网地址
        parts.addObject().put("type", "image_url").putObject("image_url")
                .put("url", "data:image/jpeg;base64," + imageBase64);
    }

    private HttpRequest newHttpRequest(ObjectNode body) {
        // 1. 地址、超时、Content-Type 都固定在这里，所有请求走同一处
        HttpRequest.Builder builder = HttpRequest.newBuilder()
                .uri(URI.create(props.baseUrl() + "/chat/completions"))
                .timeout(Duration.ofSeconds(props.timeoutSeconds()))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body.toString()));
        // 2. 有 key 才带 Bearer，离线或纯内网时留空
        if (props.apiKey() != null && !props.apiKey().isBlank()) {
            builder.header("Authorization", "Bearer " + props.apiKey());
        }
        // 3. 走网关时补内网令牌，直连时不加
        if (props.internalToken() != null && !props.internalToken().isBlank()) {
            builder.header("X-Internal-Token", props.internalToken());
        }
        return builder.build();
    }

    private String extractDelta(String data) {
        try {
            // 1. 只认 delta.content，缺字段按空串处理
            JsonNode node = mapper.readTree(data);
            return node.path("choices").path(0).path("delta").path("content").asText("");
        } catch (Exception e) {
            // 2. 心跳行和坏 JSON 都落到这里，跳过即可，不必中断整条流
            return null;
        }
    }

    // 离线模式：没配 LLM_API_KEY 时用固定逻辑跑通链路。开发期脚手架，不是降级容错。
    private boolean offline() {
        return props.isOfflineEffective();
    }

    private Decision offlineDecision(LlmRequest request) {
        // 1. 没有 key 时按 system prompt 猜角色，路由器固定路由到问诊
        String prompt = request.systemPrompt() == null ? "" : request.systemPrompt();
        if (prompt.contains("路由器")) {
            return new Decision.Route("doctor", "symptom", 0.5,
                    "离线模式：默认路由到问诊", Map.of());
        }
        // 2. 其余角色统一走离线文本，保证任何 agent 都能出话
        return new Decision.Answer(offlineText(request));
    }

    private String offlineText(LlmRequest request) {
        return "（离线模式）我收到了：" + lastUserMessage(request)
                + "\n\n配置 `LLM_API_KEY` 后，这里会变成完整的问诊回复。"
                + "\n\n离线模式下仍可验证：红旗中断、意图漏斗、Safety 审查这三条链路。";
    }

    private static String lastUserMessage(LlmRequest request) {
        // 1. 从后往前找最后一条用户消息，离线回复要回显它
        for (int i = request.messages().size() - 1; i >= 0; i--) {
            Message m = request.messages().get(i);
            if (m.role() == Message.Role.USER) {
                return m.content() == null ? "" : m.content();
            }
        }
        // 2. 一条都没有就回空串，别让拼接结果出现 null
        return "";
    }

    private static String truncate(String s) {
        // 1. null 当空串，错误日志里不出现 null 字样
        if (s == null) {
            return "";
        }
        // 2. 只截前 300 字，错误日志不该把整段响应灌进来
        return s.length() <= 300 ? s : s.substring(0, 300) + "...";
    }
}
