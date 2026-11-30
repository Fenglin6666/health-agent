package com.health.agent.platform.api;

import com.health.agent.execute.AgentRuntime;
import com.health.agent.kernel.api.KernelResult;
import com.health.agent.kernel.domain.Message;
import com.health.agent.kernel.domain.Session;
import com.health.agent.memory.DigestBuilder;
import com.health.agent.memory.Librarian;
import com.health.agent.platform.SessionStore;
import com.health.agent.platform.persistence.TurnEvent;
import com.health.agent.platform.persistence.TurnEventStore;
import com.health.agent.routing.OffTopicFilter;
import com.health.agent.routing.RoutingStats;
import com.health.agent.safety.RedFlag;
import com.health.agent.safety.RedFlagScanner;
import com.health.agent.safety.SafetyGate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 对话入口。链路：红旗扫描 → 域外过滤 → Manager 路由 → execute → Safety → 输出。
 *
 * <p>顺序不是随意的：红旗必须最先（安全优先于一切），域外过滤必须在路由之前（省一次模型调用）。
 * 业务意图只由 Manager 判断——规则不碰"这是问药还是问诊"，只回答"这句话要不要送进模型"。
 */
@RestController
@RequestMapping("/api/v1")
public class ChatController {

    private static final Logger log = LoggerFactory.getLogger(ChatController.class);

    private final SessionStore sessions;
    private final RedFlagScanner redFlags;
    private final OffTopicFilter preFilter;
    private final RoutingStats stats;
    private final AgentRuntime runtime;
    private final SafetyGate safety;
    private final DigestBuilder digestBuilder;
    private final Librarian librarian;
    private final TurnEventStore turnEvents;
    private final com.fasterxml.jackson.databind.ObjectMapper mapper;
    /** 红旗规则开关。可关是为了能验证它到底有没有用：关掉跑同一批用例，看模型自己能不能识别急症。 */
    @Value("${ha.safety.redflag-hint:true}")
    private boolean redFlagEnabled;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public ChatController(SessionStore sessions,
                          RedFlagScanner redFlags,
                          OffTopicFilter preFilter,
                          RoutingStats stats,
                          AgentRuntime runtime,
                          SafetyGate safety,
                          DigestBuilder digestBuilder,
                          Librarian librarian,
                          TurnEventStore turnEvents,
                          com.fasterxml.jackson.databind.ObjectMapper mapper) {
        this.sessions = sessions;
        this.redFlags = redFlags;
        this.preFilter = preFilter;
        this.stats = stats;
        this.runtime = runtime;
        this.safety = safety;
        this.digestBuilder = digestBuilder;
        this.librarian = librarian;
        this.turnEvents = turnEvents;
        this.mapper = mapper;
    }

    @PostMapping("/sessions")
    public Map<String, Object> createSession(
            @RequestHeader(value = "X-Tenant-Id", required = false) String tenantId,
            @RequestBody(required = false) CreateRequest request) {
        // 必须先解析再落库：创建时存 "Tenant-A"、查询时解析成 "tenant-a"，会出现刚建的会话列表里看不到
        Session session = sessions.create(request == null ? null : request.userId(),
                TenantResolver.resolve(tenantId));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("session_id", session.id());
        out.put("tenant_id", session.tenantId());
        out.put("profile_digest", digestBuilder.build(session.scopedUserId()));
        return out;
    }

    /**
     * 会话列表。侧栏用，只返回摘要，不返回消息。
     *
     * @param userId 只在这个用户范围内查，不信任前端传的其他条件
     * @param limit  上限 50，防止一次拉全库
     * @return sessions 数组
     */
    @GetMapping("/sessions")
    public Map<String, Object> listSessions(
            @RequestParam(defaultValue = "local") String userId,
            @RequestParam(defaultValue = "20") int limit,
            @RequestHeader(value = "X-Tenant-Id", required = false) String tenant) {
        String t = TenantResolver.resolve(tenant);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sessions", sessions.list(t, userId, limit));
        return out;
    }

    @PostMapping(value = "/sessions/{id}/messages", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter send(@PathVariable String id, @RequestBody ChatRequest request,
                           @RequestHeader(value = "X-Tenant-Id", required = false) String tenant) {
        SseEmitter emitter = new SseEmitter(30_000L);
        executor.execute(() -> handle(id, request, TenantResolver.resolve(tenant), emitter));
        return emitter;
    }

    /** 读会话历史，前端刷新后靠它恢复对话。只返回 USER / ASSISTANT——工具结果又长又对用户没意义。 */
    @GetMapping("/sessions/{id}")
    public Map<String, Object> session(@PathVariable String id,
                                       @RequestHeader(value = "X-Tenant-Id", required = false) String tenant) {
        Session session = sessions.find(id, TenantResolver.resolve(tenant)).orElseThrow(
                () -> new ApiErrors.NotFound("session not found: " + id));
        var history = session.messages().stream()
                .filter(m -> m.role() == Message.Role.USER || m.role() == Message.Role.ASSISTANT)
                .map(m -> {
                    // 用 LinkedHashMap 而不是 Map.of：用户消息的 name 是 null，Map.of 会抛 NPE
                    Map<String, Object> row = new LinkedHashMap<>();
                    row.put("role", m.role().name());
                    row.put("content", m.content());
                    row.put("agent", m.name() == null ? "" : m.name());
                    return row;
                })
                .toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("session_id", session.id());
        out.put("tenant_id", session.tenantId());
        out.put("turn", session.turnCount());
        out.put("messages", history);
        return out;
    }

    /**
     * 带状态的全量历史：按轮把消息和事件合并返回。
     *
     * <p>消息回答"说了什么"，事件回答"怎么走到那句话的"，分开看都只有一半。
     * 轮次不查库：turn 就是在第几条 USER 消息之后，走一遍就能还原，少一次 join 也少一份可能漂移的口径。
     */
    @GetMapping("/sessions/{id}/timeline")
    public Map<String, Object> timeline(@PathVariable String id,
                                        @RequestHeader(value = "X-Tenant-Id", required = false) String tenant) {
        Session session = sessions.find(id, TenantResolver.resolve(tenant)).orElseThrow(
                () -> new ApiErrors.NotFound("session not found: " + id));

        Map<Integer, List<Map<String, Object>>> turns = new TreeMap<>();
        int turn = 0;
        int seq = 0;
        for (var m : session.messages()) {
            if (m.role() == Message.Role.USER) {
                turn++;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("seq", ++seq);
            row.put("role", m.role().name());
            row.put("agent", m.name() == null ? "" : m.name());
            row.put("content", m.content());
            turns.computeIfAbsent(Math.max(turn, 1), k -> new ArrayList<>()).add(row);
        }

        Map<Integer, List<Map<String, Object>>> eventTurns = new TreeMap<>();
        for (TurnEvent e : turnEvents.list(id)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("seq", e.seq());
            row.put("type", e.type());
            row.put("agent", e.agent() == null ? "" : e.agent());
            row.put("detail", parseDetail(e.detail()));
            eventTurns.computeIfAbsent(e.turn(), k -> new ArrayList<>()).add(row);
        }

        Set<Integer> all = new TreeSet<>();
        all.addAll(turns.keySet());
        all.addAll(eventTurns.keySet());

        List<Map<String, Object>> out = new ArrayList<>();
        for (Integer t : all) {
            List<Map<String, Object>> evs = eventTurns.getOrDefault(t, List.of());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("turn", t);
            row.put("status", statusOf(evs));
            row.put("agents", agentsOf(evs));
            row.put("messages", turns.getOrDefault(t, List.of()));
            row.put("events", evs);
            out.add(row);
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("session_id", id);
        body.put("turn_count", out.size());
        body.put("turns", out);
        return body;
    }

    /** 一轮的结局：turn_end 的 status，没写就是 running（可能是进程中途挂了）。 */
    private static String statusOf(List<Map<String, Object>> events) {
        for (int i = events.size() - 1; i >= 0; i--) {
            if ("turn_end".equals(events.get(i).get("type"))) {
                Object d = events.get(i).get("detail");
                if (d instanceof Map<?, ?> m && m.get("status") != null) {
                    return String.valueOf(m.get("status"));
                }
            }
        }
        return "running";
    }

    /** 这一轮经过哪些 agent，按出现顺序去重——交接链一眼能看出来。 */
    private static List<String> agentsOf(List<Map<String, Object>> events) {
        List<String> out = new ArrayList<>();
        for (Map<String, Object> e : events) {
            String a = String.valueOf(e.get("agent"));
            if (!"agent_start".equals(e.get("type")) || a.isBlank() || out.contains(a)) {
                continue;
            }
            out.add(a);
        }
        return out;
    }

    private Object parseDetail(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        try {
            return mapper.readValue(json, Map.class);
        } catch (Exception e) {
            return json;
        }
    }

    /** 路由统计。口径是"有多少消息被挡在模型之外"，不是"规则承接了多少"——后者会诱导把业务判断塞进规则。 */
    @GetMapping("/routing/stats")
    public Map<String, Long> routingStats() {
        return stats.snapshot();
    }

    private void handle(String id, ChatRequest request, String tenantId, SseEmitter emitter) {
        try {
            Session session = prepare(id, request, tenantId);
            Optional<RedFlag> flag = scanRedFlag(request);
            var blocked = preFilter.check(request.text());
            if (blocked.isPresent()) {
                var b = blocked.get();
                stats.inc(b.kind());
                finish(new Reply(emitter, session, "prefilter",
                        Map.of("layer", "prefilter", "reason", b.kind())), b.reply());
                return;
            }
            runTurn(emitter, session, flag);
        } catch (Exception e) {
            fail(emitter, id, e);
        }
    }

    /** 取会话、挂当轮图片、记用户原话。只发图时存占位符，否则刷新后是个空气泡。 */
    private Session prepare(String id, ChatRequest request, String tenantId) {
        Session session = sessions.find(id, tenantId).orElseThrow(
                () -> new ApiErrors.NotFound("session not found: " + id));
        boolean hasImage = request.imageBase64() != null && !request.imageBase64().isBlank();
        if (hasImage) {
            session.turnImage(request.imageBase64());
        }
        String text = request.text() == null ? "" : request.text();
        session.addUser(text.isBlank() && hasImage ? "[图片]" : text);
        return session;
    }

    /**
     * 红旗只做内部提示，不向用户输出固定话术。
     *
     * <p>命中就回一段"请立即拨打 120"的问题是过度肯定：系统只看到一句话，不知道是不是正在发生。
     * 改成注入提示由模型组织语言，判断权归模型，规则只负责提醒它别漏。
     */
    private Optional<RedFlag> scanRedFlag(ChatRequest request) {
        if (!redFlagEnabled) {
            return Optional.empty();
        }
        Optional<RedFlag> flag = redFlags.scan(request.text(), request.age());
        if (flag.isPresent()) {
            stats.inc("redflag");
        }
        return flag;
    }

    /** 编排 + 收尾。从上一轮持有者继续，判错它会自己交接出去，所以这样是安全的。 */
    private void runTurn(SseEmitter emitter, Session session, Optional<RedFlag> flag) {
        SafetyGate.StreamGuard guard = safety.newGuard(flag.isPresent());
        AgentRuntime.TurnResult turn = runtime.run(session, flag.map(RedFlag::id).orElse(""),
                token -> emitSafe(emitter, guard, token),
                (type, data) -> {
                    if ("handoff".equals(type)) {
                        stats.inc("handoff");
                    }
                    emit(emitter, type, data);
                });
        session.turnImage(null);

        Reply reply = new Reply(emitter, session, turn.finalAgent(), Map.of(
                "layer", "runtime",
                "agent", turn.finalAgent(),
                "handoffs", turn.handoffs(),
                "steps", turn.steps()));
        if (turn.last().streamed()) {
            finishStreamed(reply, guard);
            return;
        }
        finish(reply, turn.last());
    }

    private void emitSafe(SseEmitter emitter, SafetyGate.StreamGuard guard, String token) {
        String safe = guard.feed(token);
        if (!safe.isEmpty()) {
            emit(emitter, "token", Map.of("delta", safe));
        }
    }

    private void fail(SseEmitter emitter, String id, Exception e) {
        log.error("chat failed session={}", id, e);
        // 不发 completeWithError：response 已是 text/event-stream，Spring 再渲染 JSON 会二次报错
        try {
            emit(emitter, "error", Map.of(
                    "message", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            emitter.complete();
        } catch (Exception ignored) {
            // 客户端可能已断开
        }
    }

    /** 追问候选要先发：前端收到 token 时就要知道这条气泡下面挂哪些卡片。老客户端忽略即可。 */
    private void finish(Reply reply, KernelResult result) {
        if (result.kind() == KernelResult.Kind.CLARIFY && !result.options().isEmpty()) {
            emit(reply.emitter(), "clarify", Map.of("options", result.options()));
        }
        String text = result.kind() == KernelResult.Kind.DEGRADED
                ? degradedReply(result.text())
                : (result.text() == null ? "" : result.text());
        finish(reply, text);
    }

    /** 流式回答已边生成边过闸门，这里只补落库与收尾，不再二次审查。 */
    private void finishStreamed(Reply reply, SafetyGate.StreamGuard guard) {
        String tail = guard.finish();
        if (!tail.isEmpty()) {
            emit(reply.emitter(), "token", Map.of("delta", tail));
        }
        reply.session().addAssistant(guard.text(), reply.agent());
        Map<String, Object> done = new LinkedHashMap<>(reply.meta());
        done.put("safety_issues", guard.issues());
        done.put("streamed", true);
        done.put("turn", reply.session().turnCount());
        emit(reply.emitter(), "done", done);
        reply.emitter().complete();
        librarian.consolidateAsync(reply.session());
    }

    /** 降级原因 → 用户能看懂的一句话。直接回 "timeout" 比"我不知道"更糟，它连发生了什么都没说清。 */
    private static String degradedReply(String reason) {
        return switch (reason == null ? "" : reason) {
            case "timeout" -> "这次处理超时了，没能在限定时间内完成。可以再试一次，或者把问题说得更具体一点。";
            case "max_steps_reached" -> "这个问题需要多步处理，我没能在限定步骤内完成。拆成更具体的问题再问一次会更好。";
            case "partial_done" -> "你这句话里有几件事，我处理完了一部分，剩下的没能在本轮完成。"
                    + "可以把剩下的那部分单独发一次，我接着处理。";
            default -> "这次没能处理完，请再试一次。";
        };
    }

    private void finish(Reply reply, String text) {
        Session session = reply.session();
        // 域外拦截不经过 AgentRuntime，事件要在这里补。不补的话 timeline 永远停在 running，
        // 运维看到会以为卡住了，统计里也算不出拦截率。这类请求没进模型，但同样是一轮对话。
        int turn = session.turnCount();
        turnEvents.append(TurnEvent.of(session.id(), turn, 1, "turn_start", reply.agent(), "{}", 0L));

        var verdict = safety.review(text, false);
        emit(reply.emitter(), "token", Map.of("delta", verdict.text()));
        session.addAssistant(verdict.text(), reply.agent());

        turnEvents.append(TurnEvent.of(session.id(), turn, 2, "turn_end", reply.agent(),
                "{\"status\":\"prefilter\"}", 0L));

        Map<String, Object> done = new LinkedHashMap<>(reply.meta());
        done.put("safety_issues", verdict.issues());
        // 轮次只用于观测：会话不限轮次，这个数字会一直涨
        done.put("turn", session.turnCount());
        emit(reply.emitter(), "done", done);
        reply.emitter().complete();

        // 记忆整理放最后且异步：它要调一次模型，不能拖慢用户看到的响应
        librarian.consolidateAsync(session);
    }

    /** 手动触发一次记忆整理，返回写入条数与最新画像。 */
    @PostMapping("/sessions/{id}/consolidate")
    public Map<String, Object> consolidate(@PathVariable String id,
                                           @RequestHeader(value = "X-Tenant-Id", required = false) String tenant) {
        Session session = sessions.find(id, TenantResolver.resolve(tenant)).orElseThrow(
                () -> new ApiErrors.NotFound("session not found: " + id));
        int written = librarian.consolidate(session);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("facts_written", written);
        out.put("digest", digestBuilder.build(session.scopedUserId()));
        return out;
    }

    /** 设置会话位置，供 place agent 查附近药店。坐标用高德坐标系（GCJ-02）。 */
    @PostMapping("/sessions/{id}/location")
    public Map<String, Object> setLocation(@PathVariable String id, @RequestBody LocationRequest request,
                                           @RequestHeader(value = "X-Tenant-Id", required = false) String tenant) {
        Session session = sessions.find(id, TenantResolver.resolve(tenant)).orElseThrow(
                () -> new ApiErrors.NotFound("session not found: " + id));
        session.put("lat", request.lat());
        session.put("lng", request.lng());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("ok", true);
        out.put("lat", request.lat());
        out.put("lng", request.lng());
        return out;
    }

    private void emit(SseEmitter emitter, String name, Object data) {
        try {
            emitter.send(SseEmitter.event().name(name).data(data));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** 一次回答的出口：发给谁、落到哪个会话、谁说的、带什么元数据。 */
    private record Reply(SseEmitter emitter, Session session, String agent, Map<String, Object> meta) {}

    public record LocationRequest(double lat, double lng) {}

    public record CreateRequest(String userId) {}

    /** @param imageBase64 当轮图片（base64，不带 data: 前缀）。不落库、不进历史。 */
    public record ChatRequest(String text, Integer age, String imageBase64) {}
}
