package com.health.user.auth;

import com.health.user.account.Account;
import com.health.user.account.AccountRepository;
import com.health.user.account.Email;
import com.health.user.account.PasswordHasher;
import com.health.user.account.PasswordPolicy;
import com.health.user.api.ApiException;
import org.springframework.transaction.support.TransactionOperations;

import java.util.UUID;

/**
 * 注册：验码 → 建账号 → 直接发令牌（自动登录，不再让人输一遍刚设的密码）。
 */
public class RegistrationService {

    private static final String INVALID_CODE = "验证码无效或已过期";

    private final AccountRepository accounts;
    private final VerificationCodeService codes;
    private final PasswordHasher hasher;
    private final TokenService tokens;
    private final TransactionOperations tx;

    public RegistrationService(AccountRepository accounts, VerificationCodeService codes,
                               PasswordHasher hasher, TokenService tokens, TransactionOperations tx) {
        this.accounts = accounts;
        this.codes = codes;
        this.hasher = hasher;
        this.tokens = tokens;
        this.tx = tx;
    }

    /**
     * 用验证码换一个账号与一枚令牌。
     */
    public TokenService.IssuedToken register(String email, String code, String password) {
        // 密码太短先挡住，不能让它把一次有效的验证码烧掉
        PasswordPolicy.requireAcceptable(password);
        String to = Email.normalize(email);
        return tx.execute(status -> {
            codes.consume(to, CodePurpose.REGISTER, code);
            Account account = new Account(UUID.randomUUID().toString(), to, hasher.hash(password));
            if (!accounts.insert(account)) {
                // 邮箱在"发码之后、注册之前"被别人抢注：回验证码失效，不确认这个邮箱存在
                throw ApiException.badRequest(INVALID_CODE);
            }
            return tokens.issue(account.id());
        });
    }
}
