package com.health.user.auth;

import com.health.user.account.Account;
import com.health.user.account.AccountRepository;
import com.health.user.account.Email;
import com.health.user.account.PasswordHasher;
import com.health.user.account.PasswordPolicy;
import com.health.user.api.ApiException;
import org.springframework.transaction.support.TransactionOperations;

/**
 * 改密码的两条路：忘了密码用邮箱码重设，记得密码用旧密码换。
 *
 * <p>两条路都以"旧令牌全部作废"收尾——改密码的动机通常就是怀疑有人知道了。
 */
public class PasswordService {

    private static final String NO_LIVE_CODE = "验证码无效，请重新获取";

    private final AccountRepository accounts;
    private final VerificationCodeService codes;
    private final PasswordHasher hasher;
    private final TokenService tokens;
    private final TransactionOperations tx;
    private final LoginThrottle throttle;

    public PasswordService(AccountRepository accounts, VerificationCodeService codes, PasswordHasher hasher,
                           TokenService tokens, TransactionOperations tx, LoginThrottle throttle) {
        this.accounts = accounts;
        this.codes = codes;
        this.hasher = hasher;
        this.tokens = tokens;
        this.tx = tx;
        this.throttle = throttle;
    }

    /**
     * 没登录的人用邮箱验证码重设密码。
     *
     * @throws ApiException 400：密码太短、验证码不对
     */
    public void reset(String email, String code, String newPassword) {
        // 长度先验：不能让一次有效的码被"密码太短"烧掉
        PasswordPolicy.requireAcceptable(newPassword);
        String to = Email.normalize(email);
        tx.executeWithoutResult(status -> {
            codes.consume(to, CodePurpose.RESET, code);
            Account account = accounts.findByEmail(to)
                    .orElseThrow(() -> ApiException.badRequest(NO_LIVE_CODE));
            accounts.updatePassword(account.id(), hasher.hash(newPassword));
            tokens.revokeAllFor(account.id());
        });
    }

    /**
     * 已登录的人用旧密码换新密码，并当场拿到一枚新令牌。
     *
     * @param ip 只为查锁：改密码不记失败次数，但已经被锁的账号不该还能换密码
     * @throws ApiException 400 新密码太短或旧密码不对；401 令牌不作数；423 账号还在锁里
     */
    public TokenService.IssuedToken change(String token, String oldPassword, String newPassword, String ip) {
        PasswordPolicy.requireAcceptable(newPassword);
        String accountId = tokens.authenticate(token);
        Account account = accounts.findById(accountId)
                .orElseThrow(() -> ApiException.unauthorized("令牌无效或已过期"));
        throttle.checkNotLocked(account.email(), ip);
        if (!hasher.matches(oldPassword, account.passwordHash())) {
            // 400 不是 401：401 在这一层只有一个意思——令牌不作数。旧密码打错时令牌是好的，
            // 回 401 会让前端的"401 就清令牌回登录页"把人踢出去，等于打错一个字就掉线
            throw ApiException.badRequest("旧密码不正确");
        }
        return tx.execute(status -> {
            accounts.updatePassword(accountId, hasher.hash(newPassword));
            // issue 先删旧行再写新行：旧设备上的令牌当场失效，而用户不用重新登录
            return tokens.issue(accountId);
        });
    }
}
