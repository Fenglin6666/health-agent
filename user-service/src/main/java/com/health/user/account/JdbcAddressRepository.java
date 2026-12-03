package com.health.user.account;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;

import java.util.Optional;

/**
 * address 表存取。主键 account_id，所以"一账号一条"是表结构保证的。
 */
public class JdbcAddressRepository implements AddressRepository {

    private static final RowMapper<Address> ROW = (rs, i) -> new Address(
            rs.getString("account_id"),
            rs.getString("recipient"),
            rs.getString("phone"),
            rs.getString("region"),
            rs.getString("detail"));

    private final JdbcTemplate jdbc;

    public JdbcAddressRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public Optional<Address> findByAccount(String accountId) {
        return jdbc.query(
                        "SELECT account_id, recipient, phone, region, detail FROM address WHERE account_id = ?",
                        ROW, accountId)
                .stream()
                .findFirst();
    }

    @Override
    public void save(Address address) {
        jdbc.update("INSERT INTO address (account_id, recipient, phone, region, detail) VALUES (?, ?, ?, ?, ?) "
                        + "ON DUPLICATE KEY UPDATE recipient = VALUES(recipient), phone = VALUES(phone), "
                        + "region = VALUES(region), detail = VALUES(detail)",
                address.accountId(), address.recipient(), address.phone(), address.region(), address.detail());
    }
}
