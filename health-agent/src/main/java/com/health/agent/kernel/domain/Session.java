package com.health.agent.kernel.domain;

import com.health.agent.kernel.infra.ToolResult;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * 会话状态；一个会话内的多轮对话、工具结果、路由上下文都挂在这里。
 */
public class Session {

    public static final String DEFAULT_TENANT = "default";

    private final String id;
    private final String userId;
    private final String tenantId;
    private final List<Message> messages = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, Object> attributes = new ConcurrentHashMap<>();
    private final AtomicInteger turns = new AtomicInteger();
    /** 消息序号。持久化时和 session_id 一起做唯一键，保证重试不会插出重复消息。 */
    private final AtomicInteger seq = new AtomicInteger();
    private volatile MessageSink sink = MessageSink.NOOP;
    private String activeAgent;
    /**
     * 当轮图片（base64），只活这一轮，不落库；不进 attributes 以免撑爆工具参数请求体。
     */
    private volatile String turnImage;

    public Session(String id, String userId) {
        this(id, userId, DEFAULT_TENANT);
    }

    public Session(String id, String userId, String tenantId) {
        // 1. 三个字段直接落，tenantId 缺省时兜底成默认租户；userId 空着就是匿名，不塞占位值
        this.id = id;
        this.userId = userId == null ? "" : userId;
        this.tenantId = tenantId == null || tenantId.isBlank() ? DEFAULT_TENANT : tenantId;
    }

    public String id() {
        return id;
    }

    public String userId() {
        return userId;
    }

    public String tenantId() {
        return tenantId;
    }

    /**
     * 这次对话的记忆归属。
     *
     * @return 匿名会话为空——账本、画像、习惯都不归任何人
     */
    public Optional<String> memoryOwner() {
        return OwnerKey.ofAccount(tenantId, userId);
    }

    public String activeAgent() {
        return activeAgent;
    }

    public void activeAgent(String agent) {
        this.activeAgent = agent;
    }

    public List<Message> messages() {
        synchronized (messages) {
            return List.copyOf(messages);
        }
    }

    /** 最近 n 条消息，用于组装上下文时控制 token。 */
    public List<Message> recent(int n) {
        synchronized (messages) {
            // 1. 算出起点，n 超过总数就从 0 开始
            int from = Math.max(0, messages.size() - n);
            // 2. 截取这段返回副本，避免外部改到内部列表
            return List.copyOf(messages.subList(from, messages.size()));
        }
    }

    /** 已发生的用户轮次数。仅用于观测与评测，不参与任何限制判断。 */
    public int turnCount() {
        // 会话不设轮次上限（长对话截断=逼用户重开、丢上下文），上限只在单轮内核循环 maxSteps；
        // 这里只累计用于观测，不做拒绝。
        return turns.get();
    }

    /** 已追加的消息条数（含工具结果）。 */
    public int messageSeq() {
        return seq.get();
    }

    /** 挂上持久化出口。由存储层在创建或恢复会话时调用。 */
    public void attachSink(MessageSink sink) {
        this.sink = sink == null ? MessageSink.NOOP : sink;
    }

    /**
     * 从存储恢复历史；只在反序列化时调用，正常流程别用——会绕过 MessageSink，历史写不进库。
     */
    public void restore(List<Message> history, int lastSeq) {
        // 1. 清空后用传入历史整体替换，恢复的是只读快照
        synchronized (messages) {
            messages.clear();
            messages.addAll(history);
        }
        // 2. 序号和轮次一并回填，否则恢复后序号会从 0 重来撞唯一键
        seq.set(lastSeq);
        turns.set((int) history.stream().filter(m -> m.role() == Message.Role.USER).count());
    }

    public void addUser(String text) {
        turns.incrementAndGet();
        append(Message.user(text));
    }

    public void addAssistant(String text, String agent) {
        append(Message.assistant(text, agent));
    }

    public void observe(ToolResult result) {
        append(Message.tool(result.toolName(), result.payloadForModel()));
    }

    private void append(Message message) {
        // 1. 占下一个序号并加入内存历史
        int next = seq.incrementAndGet();
        messages.add(message);
        // 2. 通过 sink 落库，序号用刚占的 next 保证内存与库一致
        sink.append(id, turns.get(), next, message);
    }

    public String turnImage() {
        return turnImage;
    }

    public void turnImage(String base64) {
        this.turnImage = base64;
    }

    public void put(String key, Object value) {
        attributes.put(key, value);
    }

    @SuppressWarnings("unchecked")
    public <T> T get(String key, T fallback) {
        Object v = attributes.get(key);
        return v == null ? fallback : (T) v;
    }

    public Map<String, Object> attributes() {
        return Map.copyOf(attributes);
    }
}
