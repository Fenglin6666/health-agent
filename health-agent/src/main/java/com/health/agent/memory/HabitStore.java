package com.health.agent.memory;

import java.util.Map;

/**
 * 用户习惯层：称呼、沟通偏好、作息等偏好，最新值有效。
 *
 * <p>偏好与健康事实的写入语义不同，不能共用一张表。
 */
public interface HabitStore {

    /** 允许的习惯键（白名单）。 */
    enum HabitKey {
        ADDRESS("称呼"),
        STYLE("沟通偏好"),
        ROUTINE("作息"),
        DIET("饮食"),
        EXERCISE("运动"),
        CONCERN("关注点");

        private final String label;

        HabitKey(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public static HabitKey of(String code) {
            // 1. 空码直接当无效，别去碰后面的比较
            if (code == null) {
                return null;
            }
            // 2. 枚举名和中文标签都认，用户传哪个都能对上
            for (HabitKey k : values()) {
                if (k.name().equalsIgnoreCase(code.trim()) || k.label.equals(code.trim())) {
                    return k;
                }
            }
            // 3. 都对不上就是非法键
            return null;
        }
    }

    /** 写入或覆盖。 */
    void put(String userId, HabitKey key, String value);

    /** 该用户的全部习惯。 */
    Map<HabitKey, String> snapshot(String userId);

    /** 清空（用户要求"忘掉我的偏好"时用）。 */
    void clear(String userId);
}
