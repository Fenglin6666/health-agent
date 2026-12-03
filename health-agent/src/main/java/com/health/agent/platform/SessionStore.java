package com.health.agent.platform;

import com.health.agent.kernel.domain.Message;
import com.health.agent.kernel.domain.Session;
import com.health.agent.platform.persistence.SessionRepository;
import com.health.agent.platform.persistence.SessionSummary;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 会话缓存 + 持久化：缓存热数据、6 小时空闲淘汰，冷数据从 SessionRepository 恢复。
 */
@Component
public class SessionStore {

    private static final Logger log = LoggerFactory.getLogger(SessionStore.class);

    /** 空闲多久后把内存副本丢掉（不影响库里的数据）。 */
    private static final Duration IDLE_TTL = Duration.ofHours(6);

    private final Map<String, Session> cache = new ConcurrentHashMap<>();
    private final Map<String, Instant> lastAccess = new ConcurrentHashMap<>();
    private final SessionRepository repo;

    public SessionStore(SessionRepository repo) {
        this.repo = repo;
    }

    public Session create(String userId) {
        return create(userId, Session.DEFAULT_TENANT);
    }

    public Session create(String userId, String tenantId) {
        // 1. 生成 id 并建会话，userId 空着就按匿名落，不塞占位值
        String id = "s_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        Session session = new Session(id, userId, tenantId);
        // 2. 挂上持久化出口，之后每条消息都会自动落库
        session.attachSink(repo::appendMessage);
        // 3. 工具通过 _owner 拿到用户归属，不让模型填——它不知道，只会编
        session.memoryOwner().ifPresent(owner -> session.put("owner", owner));
        // 4. 落库失败不阻断本轮，内存副本照常可用
        try {
            repo.create(session);
        } catch (RuntimeException e) {
            log.warn("create session failed id={}: {}", id, e.getMessage());
        }
        // 5. 进缓存并顺手清掉空闲超时的旧会话
        cache.put(id, session);
        lastAccess.put(id, Instant.now());
        evictIdle();
        return session;
    }

    /**
     * 按租户查找。找不到和租户不符都返回 empty——调用方统一按 404 处理，
     * 不区分"不存在"和"存在但无权"，避免用 404/403 的差异探测别人的会话是否存在。
     */
    public Optional<Session> find(String id, String tenantId) {
        return find(id).filter(s -> s.tenantId().equals(tenantId));
    }

    /**
     * 取会话并核对归属。
     *
     * <p>只比租户不够：账号都落在同一个默认租户下，光看租户等于谁都能读谁的会话。
     */
    public Optional<Session> find(String id, String tenantId, String userId) {
        return find(id).filter(s -> s.tenantId().equals(tenantId)
                && Objects.equals(s.userId(), userId));
    }

    public Optional<Session> find(String id) {
        // 1. 缓存命中就直接用，并刷新空闲计时，避免热会话被淘汰
        Session cached = cache.get(id);
        if (cached != null) {
            lastAccess.put(id, Instant.now());
            return Optional.of(cached);
        }
        // 2. 缓存没有就回库恢复，恢复后同样要挂 sink、补 owner 再放回缓存
        Optional<Session> loaded = repo.load(id);
        loaded.ifPresent(s -> {
            s.attachSink(repo::appendMessage);
            s.memoryOwner().ifPresent(owner -> s.put("owner", owner));
            cache.put(id, s);
            lastAccess.put(id, Instant.now());
        });
        return loaded;
    }

    /** 把"当前持有控制权的 agent"写回库。交接后立刻调用，下一轮从这里开始。 */
    public void updateActiveAgent(Session session) {
        // 1. 写回失败只记日志：这一轮已能正常回答，只是下次可能从旧 agent 开始
        try {
            repo.updateActiveAgent(session.id(), session.activeAgent());
        } catch (RuntimeException e) {
            log.warn("update active agent failed id={}: {}", session.id(), e.getMessage());
        }
    }

    /**
     * 某租户某用户的最近会话：优先查库，库里没有时退回内存缓存兜底。
     * @param tenantId 租户
     * @param userId 用户
     * @param limit 条数上限
     * @return 会话摘要列表
     */
    public List<SessionSummary> list(String tenantId, String userId, int limit) {
        // 1. 条数夹在 1~50，防止调用方传 0 或超大值拖垮查询
        int n = Math.max(1, Math.min(limit, 50));
        // 2. 以库为准，库里有数据就直接返回
        List<SessionSummary> rows = repo.listByOwner(tenantId, userId, n);
        if (!rows.isEmpty()) {
            return rows;
        }
        // 3. 库里没有才退回内存缓存兜底，按最后访问时间倒序取最近 n 条
        return cache.values().stream()
                .filter(s -> s.tenantId().equals(tenantId) && Objects.equals(s.userId(), userId))
                // 和 SQL 口径一致：没有消息的会话不是一次对话
                .filter(s -> s.turnCount() > 0)
                .sorted(Comparator.comparing(
                        (Session s) -> lastAccess.getOrDefault(s.id(), Instant.EPOCH)).reversed())
                .limit(n)
                .map(s -> SessionSummary.of(s.id(), s.turnCount(), firstUserText(s), ""))
                .toList();
    }

    private static String firstUserText(Session s) {
        return s.messages().stream()
                .filter(m -> m.role() == Message.Role.USER)
                .findFirst()
                .map(Message::content)
                .orElse("");
    }

    public int size() {
        return cache.size();
    }

    private void evictIdle() {
        // 1. 算出空闲淘汰的时间线，早于它的会话视为冷数据
        Instant cutoff = Instant.now().minus(IDLE_TTL);
        // 2. 两张表一起删：先原子摘掉访问记录，摘成功才删缓存，避免并发下删错或漏删
        lastAccess.forEach((id, seen) -> {
            if (seen.isBefore(cutoff) && lastAccess.remove(id, seen)) {
                cache.remove(id);
            }
        });
    }
}
