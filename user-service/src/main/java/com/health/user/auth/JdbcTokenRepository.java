package com.health.user.auth;

import org.springframework.jdbc.core.JdbcTemplate;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;

/**
 * token 表存取。主键是 account_id，所以一个账号天然只有一行。
 */
public class JdbcTokenRepository implements TokenRepository {

    private final JdbcTemplate jdbc;

    public JdbcTokenRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void replaceForAccount(Token token) {
        jdbc.update("DELETE FROM token WHERE account_id = ?", token.accountId());
        jdbc.update("INSERT INTO token (token_hash, account_id, issued_at, expires_at) VALUES (?, ?, ?, ?)",
                token.tokenHash(), token.accountId(),
                Timestamp.from(token.issuedAt()), Timestamp.from(token.expiresAt()));
    }

    @Override
    public void deleteForAccount(String accountId) {
        jdbc.update("DELETE FROM token WHERE account_id = ?", accountId);
    }

    @Override
    public void extend(String tokenHash, Instant expiresAt) {
        jdbc.update("UPDATE token SET expires_at = ? WHERE token_hash = ?", Timestamp.from(expiresAt), tokenHash);
    }

    @Override
    public Optional<Token> findByHash(String tokenHash) {
        return jdbc.query(
                        "SELECT token_hash, account_id, issued_at, expires_at FROM token WHERE token_hash = ?",
                        (rs, i) -> new Token(
                                rs.getString("token_hash"),
                                rs.getString("account_id"),
                                rs.getTimestamp("issued_at").toInstant(),
                                rs.getTimestamp("expires_at").toInstant()),
                        tokenHash)
                .stream()
                .findFirst();
    }
}
