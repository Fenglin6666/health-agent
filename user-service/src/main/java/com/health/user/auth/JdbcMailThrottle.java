package com.health.user.auth;

import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;

/**
 * mail_throttle 表：一个邮箱一行，所有判断都在一条 UPDATE 里完成。
 */
public class JdbcMailThrottle implements MailThrottle {

    private final JdbcTemplate jdbc;

    public JdbcMailThrottle(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Gate tryAcquire(String email, Instant now, Rule rule) {
        Timestamp at = Timestamp.from(now);
        Timestamp cooldownEdge = Timestamp.from(now.minus(rule.cooldown()));
        Timestamp windowEdge = Timestamp.from(now.minus(rule.window()));

        // 1. 先确保这一行在。并发时两个 INSERT 只会成一个，另一个落到下面的 UPDATE 上
        jdbc.update("INSERT IGNORE INTO mail_throttle (email) VALUES (?)", email);

        // 2. 判断、记账一起做。单行排他锁把并发请求串起来，查与写之间没有缝。
        //    两个 IF 有先后：sent_in_window 先读旧的 window_start，再轮到 window_start 自己改写。
        int rows = jdbc.update(
                "UPDATE mail_throttle SET "
                        + "sent_in_window = IF(window_start IS NULL OR window_start <= ?, 1, sent_in_window + 1), "
                        + "window_start = IF(window_start IS NULL OR window_start <= ?, ?, window_start), "
                        + "last_sent_at = ? "
                        + "WHERE email = ? "
                        + "AND (last_sent_at IS NULL OR last_sent_at <= ?) "
                        + "AND (window_start IS NULL OR window_start <= ? OR sent_in_window < ?)",
                windowEdge, windowEdge, at, at, email, cooldownEdge, windowEdge, rule.limit());
        if (rows > 0) {
            return Gate.ALLOWED;
        }
        // 3. 被挡住了才回头读一次，只为说清是哪条规矩——这不参与判断，读晚了也不影响结论
        return lastSentAt(email)
                .filter(sent -> sent.isAfter(now.minus(rule.cooldown())))
                .map(sent -> Gate.COOLDOWN)
                .orElse(Gate.HOURLY_LIMIT);
    }

    private Optional<Instant> lastSentAt(String email) {
        // 注意用带参的重载：jdbc.query(sql, rowMapper) 不绑定占位符，SQL 会带着 ? 发过去报语法错
        return jdbc.query("SELECT last_sent_at FROM mail_throttle WHERE email = ?",
                        (rs, i) -> rs.getTimestamp("last_sent_at"), email)
                .stream()
                .findFirst()
                .filter(Objects::nonNull)
                .map(Timestamp::toInstant);
    }
}
