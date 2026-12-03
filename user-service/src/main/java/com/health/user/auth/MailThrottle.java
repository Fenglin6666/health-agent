package com.health.user.auth;

import java.time.Duration;
import java.time.Instant;

/**
 * 发信节流：一行一个邮箱，靠**单行 UPDATE 的排他锁**把「判冷却 + 判上限 + 记一笔」压成一个动作。
 *
 * <p>为什么不是「先查有几封，再写一行」：两个并发请求会同时查到过关，然后各写一行，
 * 60 秒冷却与每小时 5 封就被一起绕过了。查与写之间必须没有缝，而在库里能做到这件事的
 * 最小代价就是"锁住那一行再算"。
 */
public interface MailThrottle {

    /** 一次发信的规矩：冷却期、统计窗口、窗口内最多几封。 */
    record Rule(Duration cooldown, Duration window, int limit) {
    }

    /** 这一次放不放行；不放行要说清是被哪条规矩挡住的（文案要用）。 */
    enum Gate {
        ALLOWED,
        COOLDOWN,
        HOURLY_LIMIT
    }

    Gate tryAcquire(String email, Instant now, Rule rule);
}
