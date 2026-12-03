package com.health.agent.platform.persistence;

import com.health.agent.kernel.domain.Message;
import com.health.agent.kernel.domain.Session;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * MySQL 实现：消息写入失败只记日志不抛，历史不可变（无更新方法）。
 */
public class JdbcSessionRepository implements SessionRepository {

    private static final Logger log = LoggerFactory.getLogger(JdbcSessionRepository.class);

    private final JdbcTemplate jdbc;

    public JdbcSessionRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void create(Session session) {
        jdbc.update("""
                        INSERT INTO session (id, tenant_id, user_id, active_agent)
                        VALUES (?, ?, ?, ?)
                        """,
                session.id(), session.tenantId(), session.userId(), session.activeAgent());
    }

    @Override
    public Optional<Session> load(String id) {
        // 1. 先查会话主记录，查不到就当不存在，由调用方统一按 404 处理
        List<SessionRow> rows = jdbc.query("""
                        SELECT id, tenant_id, user_id, active_agent
                        FROM session WHERE id = ?
                        """,
                (rs, i) -> new SessionRow(rs.getString("id"), rs.getString("tenant_id"),
                        rs.getString("user_id"), rs.getString("active_agent")),
                id);
        if (rows.isEmpty()) {
            return Optional.empty();
        }
        SessionRow row = rows.get(0);

        // 2. 空 user_id 是匿名时代留下的历史行（ADR-0014 起不再产生），没人认领，按不存在处理
        if (row.userId() == null || row.userId().isBlank()) {
            return Optional.empty();
        }

        // 3. 再拉全量历史，按 seq 排好序，恢复时顺序才对
        List<Message> history = jdbc.query("""
                        SELECT role, name, content
                        FROM message WHERE session_id = ? ORDER BY seq
                        """,
                (rs, i) -> new Message(
                        Message.Role.valueOf(rs.getString("role")),
                        rs.getString("content"),
                        rs.getString("name")),
                id);

        // 4. 序号必须取 MAX(seq) 而非条数：中途写失败会留空洞，用条数会让下次追加撞已有行被静默丢弃
        Integer maxSeq = jdbc.queryForObject(
                "SELECT COALESCE(MAX(seq), 0) FROM message WHERE session_id = ?", Integer.class, id);

        // 5. 把历史、序号、当前 agent 一起装回 Session，下次接续才有上下文
        Session session = new Session(row.id(), row.userId(), row.tenantId());
        session.restore(history, maxSeq == null ? 0 : maxSeq);
        session.activeAgent(row.activeAgent());
        return Optional.of(session);
    }

    @Override
    public void appendMessage(String sessionId, int turn, int seq, Message message) {
        try {
            // 1. INSERT IGNORE + (session_id, seq) 唯一键，重试不会插出重复；自增 id 判重不可靠
            jdbc.update("""
                            INSERT IGNORE INTO message (session_id, turn, seq, role, name, content)
                            VALUES (?, ?, ?, ?, ?, ?)
                            """,
                    sessionId, turn, seq, message.role().name(), message.name(), message.content());
        } catch (RuntimeException e) {
            // 2. 不往上抛：对话继续，但日志里必须留痕，否则"历史丢了一段"永远查不出来
            log.warn("append message failed session={} seq={}: {}", sessionId, seq, e.getMessage());
        }
    }

    @Override
    public void updateActiveAgent(String sessionId, String agent) {
        try {
            // 1. 把控制权落到库里，下一轮从新 agent 开始
            jdbc.update("UPDATE session SET active_agent = ? WHERE id = ?", agent, sessionId);
        } catch (RuntimeException e) {
            // 2. 不抛：这一轮还能正常回答，只是下次可能从错误的 agent 开始
            log.warn("update active_agent failed session={}: {}", sessionId, e.getMessage());
        }
    }

    @Override
    public List<SessionSummary> listByOwner(String tenantId, String userId, int limit) {
        return jdbc.query("""
                        SELECT s.id,
                               s.updated_at,
                               (SELECT COUNT(DISTINCT m.turn) FROM message m
                                 WHERE m.session_id = s.id) AS turns,
                               (SELECT m.content FROM message m
                                 WHERE m.session_id = s.id AND m.role = 'USER'
                                 ORDER BY m.turn ASC, m.seq ASC LIMIT 1) AS preview
                        FROM session s
                        WHERE s.tenant_id = ? AND s.user_id = ?
                          -- 没有任何消息的会话不进列表：它是"打开过页面"的痕迹，不是一次对话
                          AND EXISTS (SELECT 1 FROM message m2 WHERE m2.session_id = s.id)
                        ORDER BY s.updated_at DESC
                        LIMIT ?
                        """,
                (rs, i) -> SessionSummary.of(
                        rs.getString("id"),
                        rs.getInt("turns"),
                        rs.getString("preview"),
                        rs.getString("updated_at")),
                tenantId, userId, Math.max(1, Math.min(limit, 50)));
    }

    @Override
    public long count() {
        Long n = jdbc.queryForObject("SELECT COUNT(*) FROM session", Long.class);
        return n == null ? 0 : n;
    }

    private record SessionRow(String id, String tenantId, String userId, String activeAgent) {}
}
