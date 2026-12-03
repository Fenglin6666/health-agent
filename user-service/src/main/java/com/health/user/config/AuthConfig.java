package com.health.user.config;

import com.health.user.account.AccountRepository;
import com.health.user.account.AddressRepository;
import com.health.user.account.AddressService;
import com.health.user.account.PasswordHasher;
import com.health.user.auth.LoginAttemptRepository;
import com.health.user.auth.LoginService;
import com.health.user.auth.LoginThrottle;
import com.health.user.auth.PasswordService;
import com.health.user.auth.RegistrationService;
import com.health.user.auth.TokenRepository;
import com.health.user.auth.TokenService;
import com.health.user.auth.MailThrottle;
import com.health.user.auth.VerificationCodeRepository;
import com.health.user.auth.VerificationCodeService;
import com.health.user.mail.MailGateway;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;

/**
 * 账号域的装配；domain 类不依赖框架，单测可直接 new。
 */
@Configuration
public class AuthConfig {

    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    public PasswordHasher passwordHasher() {
        return new PasswordHasher();
    }

    @Bean
    public TokenService tokenService(TokenRepository tokens, Clock clock) {
        return new TokenService(tokens, clock);
    }

    @Bean
    public VerificationCodeService verificationCodeService(VerificationCodeRepository codes,
                                                           MailThrottle throttle,
                                                           AccountRepository accounts,
                                                           MailGateway mail,
                                                           Clock clock) {
        return new VerificationCodeService(codes, throttle, accounts, mail, clock);
    }

    @Bean
    public RegistrationService registrationService(AccountRepository accounts,
                                                   VerificationCodeService codes,
                                                   PasswordHasher hasher,
                                                   TokenService tokens,
                                                   TransactionOperations tx) {
        // 建账号与发令牌必须同一事务：只成功一半会留下一个登不进去的账号
        return new RegistrationService(accounts, codes, hasher, tokens, tx);
    }

    @Bean
    public AddressService addressService(AddressRepository addresses) {
        return new AddressService(addresses);
    }

    @Bean
    public LoginThrottle loginThrottle(LoginAttemptRepository attempts, Clock clock) {
        return new LoginThrottle(attempts, clock);
    }

    @Bean
    public PasswordService passwordService(AccountRepository accounts, VerificationCodeService codes,
                                           PasswordHasher hasher, TokenService tokens, TransactionOperations tx,
                                           LoginThrottle throttle) {
        return new PasswordService(accounts, codes, hasher, tokens, tx, throttle);
    }

    @Bean
    public LoginService loginService(AccountRepository accounts, PasswordHasher hasher,
                                     TokenService tokens, LoginThrottle throttle, TransactionOperations tx) {
        return new LoginService(accounts, hasher, tokens, throttle, tx);
    }
}
