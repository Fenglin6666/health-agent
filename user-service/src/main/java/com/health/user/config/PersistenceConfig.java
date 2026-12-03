package com.health.user.config;

import com.health.user.account.AccountRepository;
import com.health.user.account.AddressRepository;
import com.health.user.account.InMemoryAddressRepository;
import com.health.user.account.InMemoryAccountRepository;
import com.health.user.account.JdbcAccountRepository;
import com.health.user.account.JdbcAddressRepository;
import com.health.user.auth.InMemoryLoginAttemptRepository;
import com.health.user.auth.InMemoryMailThrottle;
import com.health.user.auth.InMemoryTokenRepository;
import com.health.user.auth.InMemoryVerificationCodeRepository;
import com.health.user.auth.JdbcLoginAttemptRepository;
import com.health.user.auth.JdbcMailThrottle;
import com.health.user.auth.JdbcTokenRepository;
import com.health.user.auth.JdbcVerificationCodeRepository;
import com.health.user.auth.LoginAttemptRepository;
import com.health.user.auth.MailThrottle;
import com.health.user.auth.TokenRepository;
import com.health.user.auth.VerificationCodeRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionOperations;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 持久化装配：默认 JDBC，连不上即启动失败；mode=memory 是显式调试开关。
 */
@Configuration
public class PersistenceConfig {

    @Bean
    public AccountRepository accountRepository(JdbcTemplate jdbc,
                                               @Value("${ha.persistence.mode:jdbc}") String mode) {
        return memory(mode) ? new InMemoryAccountRepository() : new JdbcAccountRepository(jdbc);
    }

    @Bean
    public VerificationCodeRepository verificationCodeRepository(
            JdbcTemplate jdbc, @Value("${ha.persistence.mode:jdbc}") String mode) {
        return memory(mode)
                ? new InMemoryVerificationCodeRepository()
                : new JdbcVerificationCodeRepository(jdbc);
    }

    @Bean
    public MailThrottle mailThrottle(JdbcTemplate jdbc,
                                     @Value("${ha.persistence.mode:jdbc}") String mode) {
        return memory(mode) ? new InMemoryMailThrottle() : new JdbcMailThrottle(jdbc);
    }

    @Bean
    public TokenRepository tokenRepository(JdbcTemplate jdbc,
                                           @Value("${ha.persistence.mode:jdbc}") String mode) {
        return memory(mode) ? new InMemoryTokenRepository() : new JdbcTokenRepository(jdbc);
    }

    @Bean
    public LoginAttemptRepository loginAttemptRepository(JdbcTemplate jdbc,
                                                         @Value("${ha.persistence.mode:jdbc}") String mode) {
        return memory(mode) ? new InMemoryLoginAttemptRepository() : new JdbcLoginAttemptRepository(jdbc);
    }

    @Bean
    public AddressRepository addressRepository(JdbcTemplate jdbc,
                                               @Value("${ha.persistence.mode:jdbc}") String mode) {
        return memory(mode) ? new InMemoryAddressRepository() : new JdbcAddressRepository(jdbc);
    }

    static boolean memory(String mode) {
        return "memory".equalsIgnoreCase(mode);
    }

    /** 只有真连库的模式才验；memory 模式本来就不该碰数据库。 */
    @Bean
    @ConditionalOnProperty(name = "ha.persistence.mode", havingValue = "jdbc", matchIfMissing = true)
    public DatabaseStartupCheck databaseStartupCheck(JdbcTemplate jdbc) {
        return new DatabaseStartupCheck(jdbc);
    }

    /**
     * 内存模式给的是空事务：真正的 DataSourceTransactionManager 一开事务就要拿连接，
     * 会把"不连库也能跑单测"这件事破坏掉。
     */
    @Bean
    public TransactionOperations transactionOperations(
            PlatformTransactionManager txManager,
            @Value("${ha.persistence.mode:jdbc}") String mode) {
        return memory(mode) ? TransactionOperations.withoutTransaction() : new TransactionTemplate(txManager);
    }
}
