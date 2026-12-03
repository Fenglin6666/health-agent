package com.health.user.config;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * 启动即验库：连不上、或库在但表没建，都直接启动失败，不留一个"起来了但什么都干不了"的进程。
 */
public final class DatabaseStartupCheck {

    public DatabaseStartupCheck(JdbcTemplate jdbc) {
        // 查一张表而不是 SELECT 1：只通库不建表也要在这里被拦住
        jdbc.queryForObject("SELECT COUNT(*) FROM account", Integer.class);
    }
}
