package com.health.user.account;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.Optional;

/**
 * account 表存取。按邮箱与按 id 查的是同一张表，共用一个行映射。
 */
public class JdbcAccountRepository implements AccountRepository {

    private static final RowMapper<Account> ROW = (rs, i) ->
            new Account(rs.getString("id"), rs.getString("email"), rs.getString("password_hash"));

    private final JdbcTemplate jdbc;

    public JdbcAccountRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Account> findByEmail(String email) {
        return jdbc.query("SELECT id, email, password_hash FROM account WHERE email = ?", ROW, email)
                .stream()
                .findFirst();
    }

    @Override
    public Optional<Account> findById(String id) {
        return jdbc.query("SELECT id, email, password_hash FROM account WHERE id = ?", ROW, id)
                .stream()
                .findFirst();
    }

    @Override
    public boolean insert(Account account) {
        try {
            jdbc.update("INSERT INTO account (id, email, password_hash) VALUES (?, ?, ?)",
                    account.id(), account.email(), account.passwordHash());
            return true;
        } catch (DuplicateKeyException e) {
            return false;
        }
    }

    @Override
    public void updatePassword(String id, String passwordHash) {
        jdbc.update("UPDATE account SET password_hash = ? WHERE id = ?", passwordHash, id);
    }
}
