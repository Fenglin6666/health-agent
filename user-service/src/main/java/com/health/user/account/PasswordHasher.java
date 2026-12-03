package com.health.user.account;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * 密码哈希。cost 12 是当前机器上"一次约 0.3 秒"的档位：够贵挡住离线爆破，又不至于拖垮登录。
 */
public class PasswordHasher {

    private static final int COST = 12;

    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder(COST);
    /** 邮箱不存在时拿它陪跑一次：不定这个值，"没这个账号"会比"密码错"快 0.3 秒。 */
    private final String decoyHash = encoder.encode("decoy-never-matches");

    public String hash(String raw) {
        return encoder.encode(raw);
    }

    public boolean matches(String raw, String hash) {
        return encoder.matches(raw, hash);
    }

    /**
     * 邮箱不存在时也走一遍同样昂贵的比较，让耗时与"密码错"一致。
     */
    public void matchAgainstDecoy(String raw) {
        encoder.matches(raw == null ? "" : raw, decoyHash);
    }
}
