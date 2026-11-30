package com.health.agent.memory;

import org.springframework.jdbc.core.JdbcTemplate;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * 习惯层的 MySQL 实现：upsert 覆盖写入，无历史与审计字段。
 */
public class JdbcHabitStore implements HabitStore {

    private final JdbcTemplate jdbc;

    public JdbcHabitStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void put(String userId, HabitKey key, String value) {
        if (userId == null || key == null || value == null || value.isBlank()) {
            return;
        }
        jdbc.update("""
                INSERT INTO user_habit (owner, habit_key, habit_value, updated_at)
                VALUES (?, ?, ?, NOW(3))
                ON DUPLICATE KEY UPDATE habit_value = VALUES(habit_value), updated_at = NOW(3)
                """, userId, key.name(), value.trim());
    }

    @Override
    public Map<HabitKey, String> snapshot(String userId) {
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT habit_key, habit_value FROM user_habit WHERE owner = ?", userId);
        Map<HabitKey, String> out = new EnumMap<>(HabitKey.class);
        for (Map<String, Object> row : rows) {
            HabitKey k = HabitKey.of(String.valueOf(row.get("habit_key")));
            if (k != null) {
                out.put(k, String.valueOf(row.get("habit_value")));
            }
        }
        return out;
    }

    @Override
    public void clear(String userId) {
        jdbc.update("DELETE FROM user_habit WHERE owner = ?", userId);
    }
}
