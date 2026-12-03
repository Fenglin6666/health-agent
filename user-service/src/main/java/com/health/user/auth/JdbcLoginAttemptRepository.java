package com.health.user.auth;

import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.util.Optional;

/**
 * login_failure 表存取。主键 (email, ip)：一个人换了网络就是另一条记录。
 */
public class JdbcLoginAttemptRepository implements LoginAttemptRepository {

    private final JdbcTemplate jdbc;

    public JdbcLoginAttemptRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<LoginAttempt> find(String email, String ip) {
        return jdbc.query(
                        "SELECT email, ip, failures, locked_until FROM login_failure WHERE email = ? AND ip = ?",
                        (rs, i) -> new LoginAttempt(
                                rs.getString("email"),
                                rs.getString("ip"),
                                rs.getInt("failures"),
                                rs.getTimestamp("locked_until") == null
                                        ? null : rs.getTimestamp("locked_until").toInstant()),
                        email, ip)
                .stream()
                .findFirst();
    }

    @Override
    public void save(LoginAttempt attempt) {
        jdbc.update("INSERT INTO login_failure (email, ip, failures, locked_until, updated_at) "
                        + "VALUES (?, ?, ?, ?, CURRENT_TIMESTAMP(3)) "
                        + "ON DUPLICATE KEY UPDATE failures = VALUES(failures), "
                        + "locked_until = VALUES(locked_until), updated_at = CURRENT_TIMESTAMP(3)",
                attempt.email(), attempt.ip(), attempt.failures(),
                attempt.lockedUntil() == null ? null : Timestamp.from(attempt.lockedUntil()));
    }

    @Override
    public void clear(String email, String ip) {
        jdbc.update("DELETE FROM login_failure WHERE email = ? AND ip = ?", email, ip);
    }
}
