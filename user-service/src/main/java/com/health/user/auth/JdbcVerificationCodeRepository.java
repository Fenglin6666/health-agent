package com.health.user.auth;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

/**
 * verification_code 表存取。
 */
public class JdbcVerificationCodeRepository implements VerificationCodeRepository {

    private static final String COLUMNS = "id, email, purpose, code_hash, created_at, expires_at, consumed_at, attempts";

    private static final RowMapper<VerificationCode> ROW = (rs, i) -> new VerificationCode(
            rs.getLong("id"),
            rs.getString("email"),
            CodePurpose.valueOf(rs.getString("purpose")),
            rs.getString("code_hash"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("expires_at").toInstant(),
            rs.getTimestamp("consumed_at") == null ? null : rs.getTimestamp("consumed_at").toInstant(),
            rs.getInt("attempts"));

    private final JdbcTemplate jdbc;

    public JdbcVerificationCodeRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void save(VerificationCode code) {
        // created_at 由调用方给：发信时刻就是发冷却与每小时上限的起算点，不交给库的默认值
        jdbc.update("INSERT INTO verification_code (email, purpose, code_hash, created_at, expires_at, consumed_at, attempts) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)",
                code.email(), code.purpose().name(), code.codeHash(), Timestamp.from(code.createdAt()),
                Timestamp.from(code.expiresAt()),
                code.consumedAt() == null ? null : Timestamp.from(code.consumedAt()),
                code.attempts());
    }

    @Override
    public Optional<VerificationCode> findLatestUnconsumed(String email, CodePurpose purpose) {
        return jdbc.query(
                        "SELECT " + COLUMNS + " FROM verification_code "
                                + "WHERE email = ? AND purpose = ? AND consumed_at IS NULL ORDER BY id DESC LIMIT 1",
                        ROW, email, purpose.name())
                .stream()
                .findFirst();
    }

    @Override
    public int countSentSince(String email, Instant since) {
        Integer n = jdbc.queryForObject(
                "SELECT COUNT(*) FROM verification_code WHERE email = ? AND created_at >= ?",
                Integer.class, email, Timestamp.from(since));
        return n == null ? 0 : n;
    }

    @Override
    public void markConsumed(long id, Instant at) {
        jdbc.update("UPDATE verification_code SET consumed_at = ? WHERE id = ?", Timestamp.from(at), id);
    }

    @Override
    public void setAttempts(long id, int attempts) {
        jdbc.update("UPDATE verification_code SET attempts = ? WHERE id = ?", attempts, id);
    }
}
