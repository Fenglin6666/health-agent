package com.health.user.auth;

import com.health.user.account.Account;
import com.health.user.account.AccountRepository;
import com.health.user.account.Email;
import com.health.user.account.PasswordHasher;
import com.health.user.api.ApiException;

import org.springframework.transaction.support.TransactionOperations;

import java.util.Optional;

/**
 * 登录与退出。登录成功即取代旧令牌——一个账号同时只有一枚有效令牌。
 */
public class LoginService {

    /** 邮箱不存在与密码错共用一个答复：分开写就等于告诉别人这个邮箱有没有账号。 */
    private static final String BAD_CREDENTIALS = "邮箱或密码不正确";

    private final AccountRepository accounts;
    private final PasswordHasher hasher;
    private final TokenService tokens;
    private final LoginThrottle throttle;
    private final TransactionOperations tx;

    public LoginService(AccountRepository accounts, PasswordHasher hasher, TokenService tokens,
                        LoginThrottle throttle, TransactionOperations tx) {
        this.accounts = accounts;
        this.hasher = hasher;
        this.tokens = tokens;
        this.throttle = throttle;
        this.tx = tx;
    }

    /**
     * 邮箱加密码换一枚令牌。
     *
     * @param ip 失败计数按 (邮箱, IP) 走，所以这个值必须是真的来源，不能由调用方自己编
     * @throws ApiException 401 凭据不对；423 还在锁里
     */
    public TokenService.IssuedToken signIn(String email, String password, String ip) {
        String to = Email.normalize(email);
        throttle.checkNotLocked(to, ip);
        Optional<Account> account = accounts.findByEmail(to);
        if (account.isEmpty()) {
            // 陪跑一次 bcrypt：不然"没这个邮箱"会比"密码错"快一截，用计时就能筛出谁注册过
            hasher.matchAgainstDecoy(password);
            throttle.recordFailure(to, ip);
            throw ApiException.unauthorized(BAD_CREDENTIALS);
        }
        if (!hasher.matches(password, account.get().passwordHash())) {
            throttle.recordFailure(to, ip);
            throw ApiException.unauthorized(BAD_CREDENTIALS);
        }
        throttle.clear(to, ip);
        // 删旧行与写新行必须原子：并发登录各删一次，会留下"有账号没令牌"的中间态
        return tx.execute(status -> tokens.issue(account.get().id()));
    }

    /**
     * 退出登录：删掉这枚令牌。
     *
     * @throws ApiException 401：没带令牌、令牌已经失效
     */
    public void logout(String token) {
        if (!tokens.revoke(token)) {
            throw ApiException.unauthorized("令牌无效或已过期");
        }
    }
}
