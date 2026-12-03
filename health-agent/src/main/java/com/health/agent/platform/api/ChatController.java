package com.health.agent.platform.api;

import com.health.agent.execute.AgentRuntime;
import com.health.agent.kernel.api.KernelResult;
import com.health.agent.kernel.domain.Message;
import com.health.agent.kernel.domain.Session;
import com.health.agent.memory.DigestBuilder;
import com.health.agent.memory.Librarian;
import com.health.agent.platform.SessionStore;
import com.health.agent.platform.identity.RequestIdentity;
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
    private final RequestIdentity identity;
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
                          RequestIdentity identity,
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
        this.identity = identity;
        this.mapper = mapper;
    }

    @PostMapping("/sessions")
    public Map<String, Object> createSession(
            @RequestHeader(value = "Authorization", required = false) String auth) {
        // 1. 归属只从身份来：登录了就是那个账号，没登录就是匿名。请求里说什么都不算
        RequestIdentity.Caller who = identity.caller(auth);
        Session session = sessions.create(who.userId(), who.tenantId());
        // 2. 返回会话标识、租户、画像，前端拿到就能直接开始对话；匿名没有画像
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("session_id", session.id());
        out.put("tenant_id", session.tenantId());
        out.put("profile_digest", session.memoryOwner().map(digestBuilder::build).orElse(""));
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
            @RequestParam(defaultValue = "20") int limit,
            @RequestHeader(value = "Authorization", required = false) String auth) {
        // 1. 只看得到自己的：userId 以前是查询参数，现在只能从令牌里来
        RequestIdentity.Caller who = identity.caller(auth);
        Map<String, Object> out = new LinkedHashMap<>();
        // 2. 匿名会话之间没有区别，一列就会把所有人的对话列给自己，所以干脆不列（ADR-0009）
        if (who.userId().isBlank()) {
            out.put("sessions", List.of());
            return out;
        }
        // 3. 截断交给存储层，这里不重复判断
        out.put("sessions", sessions.list(who.tenantId(), who.userId(), limit));
        return out;
    }

    @PostMapping(value = "/sessions/{id}/messages", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter send(@PathVariable String id, @RequestBody ChatRequest request,
                           @RequestHeader(value = "Authorization", required = false) String auth) {
        // 1. 鉴权在这一刻做完：这一轮一旦开始就不再回头看，中途被踢也要把话说完
        RequestIdentity.Caller who = identity.caller(auth);
        // 2. 30 秒是兜底超时，正常收尾走 complete
        SseEmitter emitter = new SseEmitter(30_000L);
        // 3. 编排放虚拟线程，接口立刻返回，token 边生成边推
        executor.execute(() -> handle(id, request, who, emitter));
        // 3. emitter 交给 Spring 托管，这里不 complete
        return emitter;
    }

    /** 读会话历史，前端刷新后靠它恢复对话。只返回 USER / ASSISTANT——工具结果又长又对用户没意义。 */
    @GetMapping("/sessions/{id}")
    public Map<String, Object> session(@PathVariable String id,
                                       @RequestHeader(value = "Authorization", required = false) String auth) {
        // 1. 会话不存在直接 404，不返回空历史
        Session session = findOwned(id, auth).orElseThrow(
                () -> new ApiErrors.NotFound("session not found: " + id));
        // 2. 只留用户和助手两类消息，工具结果对用户没意义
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
        // 3. 外层带上会话标识和轮次，前端刷新后靠它恢复上下文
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
                                        @RequestHeader(value = "Authorization", required = false) String auth) {
        // 1. 会话不存在直接 404，不返回空时间线
        Session session = findOwned(id, auth).orElseThrow(
                () -> new ApiErrors.NotFound("session not found: " + id));

        // 2. 消息按"第几条 USER"归轮，顺便编上全局序号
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

        // 3. 事件自带轮次，直接按轮分组
        Map<Integer, List<Map<String, Object>>> eventTurns = new TreeMap<>();
        for (TurnEvent e : turnEvents.list(id)) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("seq", e.seq());
            row.put("type", e.type());
            row.put("agent", e.agent() == null ? "" : e.agent());
            row.put("detail", parseDetail(e.detail()));
            eventTurns.computeIfAbsent(e.turn(), k -> new ArrayList<>()).add(row);
        }

        // 4. 两边轮次取并集，只在一边出现的轮也要返回
        Set<Integer> all = new TreeSet<>();
        all.addAll(turns.keySet());
        all.addAll(eventTurns.keySet());

        // 5. 逐轮拼成"消息 + 事件 + 结局"，前端一次拿到全部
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

        // 6. 外层再包一层，带上会话标识和轮数
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("session_id", id);
        body.put("turn_count", out.size());
        body.put("turns", out);
        return body;
    }

    /** 一轮的结局：turn_end 的 status，没写就是 running（可能是进程中途挂了）。 */
    private static String statusOf(List<Map<String, Object>> events) {
        // 1. 从后往前找，一轮只有一个 turn_end，最后一个才是这轮的结局
        for (int i = events.size() - 1; i >= 0; i--) {
            if ("turn_end".equals(events.get(i).get("type"))) {
                Object d = events.get(i).get("detail");
                // 2. detail 解析失败时不是 Map，按"没写状态"处理
                if (d instanceof Map<?, ?> m && m.get("status") != null) {
                    return String.valueOf(m.get("status"));
                }
            }
        }
        // 3. 一条都没找到说明这一轮没走完，标 running 让运维能看出来
        return "running";
    }

    /** 这一轮经过哪些 agent，按出现顺序去重——交接链一眼能看出来。 */
    private static List<String> agentsOf(List<Map<String, Object>> events) {
        // 1. 只看 agent_start，别的类型没有"谁在跑"的语义
        List<String> out = new ArrayList<>();
        for (Map<String, Object> e : events) {
            String a = String.valueOf(e.get("agent"));
            if (!"agent_start".equals(e.get("type")) || a.isBlank() || out.contains(a)) {
                continue;
            }
            out.add(a);
        }
        // 2. 顺序就是交接链，去重但不排序
        return out;
    }

    /** 按"这次是谁"取会话；别人账号的会话一律当不存在。 */
    private Optional<Session> findOwned(String id, String auth) {
        RequestIdentity.Caller who = identity.caller(auth);
        return sessions.find(id, who.tenantId(), who.userId());
    }

    private Object parseDetail(String json) {
        // 1. 空 detail 当空对象，前端不用判 null
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        // 2. 解析失败原样返回字符串，宁可难看也不丢信息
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

    private void handle(String id, ChatRequest request, RequestIdentity.Caller who, SseEmitter emitter) {
        try {
            // 1. 取会话并记下用户原话，后面每一步都基于这条消息
            Session session = prepare(id, request, who);
            // 2. 红旗扫描只产出提示，不产出固定话术
            Optional<RedFlag> flag = scanRedFlag(request);
            // 3. 域外过滤放在路由之前：挡掉就省一次模型调用
            var blocked = preFilter.check(request.text());
            if (blocked.isPresent()) {
                var b = blocked.get();
                stats.inc(b.kind());
                // 4. 挡掉了直接回固定话术，不进模型
                finish(new Reply(emitter, session, "prefilter",
                        Map.of("layer", "prefilter", "reason", b.kind())), b.reply());
                return;
            }
            // 5. 送进编排，业务意图由 Manager 判断
            runTurn(emitter, session, flag);
        } catch (Exception e) {
            // 6. 任何异常都要给前端一个 error 事件，否则连接会一直挂着
            fail(emitter, id, e);
        }
    }

    /** 取会话、挂当轮图片、记用户原话。只发图时存占位符，否则刷新后是个空气泡。 */
    private Session prepare(String id, ChatRequest request, RequestIdentity.Caller who) {
        // 1. 会话必须已存在，找不到就 404，不顺手新建
        Session session = sessions.find(id, who.tenantId(), who.userId()).orElseThrow(
                () -> new ApiErrors.NotFound("session not found: " + id));
        // 2. 图片只挂当轮，下一轮不再带
        boolean hasImage = request.imageBase64() != null && !request.imageBase64().isBlank();
        if (hasImage) {
            session.turnImage(request.imageBase64());
        }
        // 3. 只发图时存占位符，否则刷新后是个空气泡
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
        // 1. 开关关掉就当没命中，用来验证规则本身有没有用
        if (!redFlagEnabled) {
            return Optional.empty();
        }
        // 2. 命中要计数，否则不知道规则到底覆盖了多少
        Optional<RedFlag> flag = redFlags.scan(request.text(), request.age());
        if (flag.isPresent()) {
            stats.inc("redflag");
        }
        return flag;
    }

    /** 编排 + 收尾。从上一轮持有者继续，判错它会自己交接出去，所以这样是安全的。 */
    private void runTurn(SseEmitter emitter, Session session, Optional<RedFlag> flag) {
        // 1. 每个流一个闸门，句子没写完就先压着，避免敏感片段已经发出去
        SafetyGate.StreamGuard guard = safety.newGuard(flag.isPresent());
        // 2. 红旗 id 当额外上下文传给编排，由模型组织语言
        AgentRuntime.TurnResult turn = runtime.run(session, flag.map(RedFlag::id).orElse(""),
                token -> emitSafe(emitter, guard, token),
                (type, data) -> {
                    if ("handoff".equals(type)) {
                        stats.inc("handoff");
                    }
                    emit(emitter, type, data);
                });
        // 3. 图片属于这一轮，用完立刻清掉
        session.turnImage(null);
        // 4. 出口元数据带上停在谁身上、交接几次、跑了几步
        Reply reply = new Reply(emitter, session, turn.finalAgent(), Map.of(
                "layer", "runtime",
                "agent", turn.finalAgent(),
                "handoffs", turn.handoffs(),
                "steps", turn.steps()));
        // 5. 流式已经边生成边过闸门，只补收尾；非流式还要整体审一遍
        if (turn.last().streamed()) {
            finishStreamed(reply, guard);
            return;
        }
        finish(reply, turn.last());
    }

    private void emitSafe(SseEmitter emitter, SafetyGate.StreamGuard guard, String token) {
        // 1. 先过闸门，它可能一个字都不放行
        String safe = guard.feed(token);
        // 2. 有内容才发，空事件会让前端收到一堆空 delta
        if (!safe.isEmpty()) {
            emit(emitter, "token", Map.of("delta", safe));
        }
    }

    private void fail(SseEmitter emitter, String id, Exception e) {
        // 1. 先记完整堆栈，前端那条消息只有一句话
        log.error("chat failed session={}", id, e);
        // 不发 completeWithError：response 已是 text/event-stream，Spring 再渲染 JSON 会二次报错
        try {
            // 2. 用 error 事件告诉前端失败了，它才知道该收起"正在输入"
            emit(emitter, "error", Map.of(
                    "message", e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
            emitter.complete();
        } catch (Exception ignored) {
            // 3. 客户端可能已断开，这里再抛也没人收
        }
    }

    /** 追问候选要先发：前端收到 token 时就要知道这条气泡下面挂哪些卡片。老客户端忽略即可。 */
    private void finish(Reply reply, KernelResult result) {
        // 1. 追问候选先发，前端收到 token 时就要知道挂哪些卡片
        if (result.kind() == KernelResult.Kind.CLARIFY && !result.options().isEmpty()) {
            emit(reply.emitter(), "clarify", Map.of("options", result.options()));
        }
        // 2. 降级原因翻成人话，直接回 "timeout" 等于什么都没说
        String text = result.kind() == KernelResult.Kind.DEGRADED
                ? degradedReply(result.text())
                : (result.text() == null ? "" : result.text());
        // 3. 交给统一出口落库并收尾
        finish(reply, text);
    }

    /** 流式回答已边生成边过闸门，这里只补落库与收尾，不再二次审查。 */
    private void finishStreamed(Reply reply, SafetyGate.StreamGuard guard) {
        // 1. 闸门里可能还压着尾巴，先吐完再收尾
        String tail = guard.finish();
        if (!tail.isEmpty()) {
            emit(reply.emitter(), "token", Map.of("delta", tail));
        }
        // 2. 落库用闸门处理后的全文，不是模型的原始输出
        reply.session().addAssistant(guard.text(), reply.agent());
        // 3. done 事件带上安全问题和轮次，前端据此结束气泡
        Map<String, Object> done = new LinkedHashMap<>(reply.meta());
        done.put("safety_issues", guard.issues());
        done.put("streamed", true);
        done.put("turn", reply.session().turnCount());
        emit(reply.emitter(), "done", done);
        reply.emitter().complete();
        // 4. 记忆整理异步，别拖住已经结束的响应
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
        // 1. 域外拦截没进 AgentRuntime，事件要在这里补，否则 timeline 永远停在 running
        int turn = session.turnCount();
        turnEvents.append(TurnEvent.of(session.id(), turn, 1, "turn_start", reply.agent(), "{}", 0L));

        // 2. 非流式文本整体过一遍安全闸门再发
        var verdict = safety.review(text, false);
        emit(reply.emitter(), "token", Map.of("delta", verdict.text()));
        session.addAssistant(verdict.text(), reply.agent());

        // 3. 补 turn_end，统计里才算得出拦截率
        turnEvents.append(TurnEvent.of(session.id(), turn, 2, "turn_end", reply.agent(),
                "{\"status\":\"prefilter\"}", 0L));

        // 4. done 收尾，轮次只用于观测（会话不限轮次，这个数字会一直涨）
        Map<String, Object> done = new LinkedHashMap<>(reply.meta());
        done.put("safety_issues", verdict.issues());
        done.put("turn", session.turnCount());
        emit(reply.emitter(), "done", done);
        reply.emitter().complete();

        // 5. 记忆整理放最后且异步，它要调一次模型，不能拖慢用户看到的响应
        librarian.consolidateAsync(session);
    }

    /** 手动触发一次记忆整理，返回写入条数与最新画像。 */
    @PostMapping("/sessions/{id}/consolidate")
    public Map<String, Object> consolidate(@PathVariable String id,
                                           @RequestHeader(value = "Authorization", required = false) String auth) {
        // 1. 会话不存在直接 404
        Session session = findOwned(id, auth).orElseThrow(
                () -> new ApiErrors.NotFound("session not found: " + id));
        // 2. 同步整理一次，手动触发要能立刻看到结果
        int written = librarian.consolidate(session);
        // 3. 回写入条数和最新画像，前端据此判断有没有新事实
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("facts_written", written);
        out.put("digest", session.memoryOwner().map(digestBuilder::build).orElse(""));
        return out;
    }

    /** 设置会话位置，供 place agent 查附近药店。坐标用高德坐标系（GCJ-02）。 */
    @PostMapping("/sessions/{id}/location")
    public Map<String, Object> setLocation(@PathVariable String id, @RequestBody LocationRequest request,
                                           @RequestHeader(value = "Authorization", required = false) String auth) {
        // 1. 会话不存在直接 404
        Session session = findOwned(id, auth).orElseThrow(
                () -> new ApiErrors.NotFound("session not found: " + id));
        // 2. 坐标存会话，place agent 查附近药店时从这里读
        session.put("lat", request.lat());
        session.put("lng", request.lng());
        // 3. 回写一遍，前端据此确认已经生效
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

    /** @param imageBase64 当轮图片（base64，不带 data: 前缀）。不落库、不进历史。 */
    public record ChatRequest(String text, Integer age, String imageBase64) {}
}
