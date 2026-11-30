package com.health.agent.platform.config;

import com.health.agent.memory.ContradictionStore;
import com.health.agent.memory.FactLedger;
import com.health.agent.memory.HabitStore;
import com.health.agent.memory.InMemoryContradictionStore;
import com.health.agent.memory.InMemoryHabitStore;
import com.health.agent.memory.InMemoryFactLedger;
import com.health.agent.memory.JdbcContradictionStore;
import com.health.agent.memory.JdbcHabitStore;
import com.health.agent.memory.JdbcFactLedger;
import com.health.agent.platform.feedback.FeedbackRepository;
import com.health.agent.platform.feedback.InMemoryFeedbackRepository;
import com.health.agent.platform.feedback.JdbcFeedbackRepository;
import com.health.agent.platform.persistence.InMemorySessionRepository;
import com.health.agent.platform.persistence.InMemoryTurnEventStore;
import com.health.agent.platform.persistence.JdbcTurnEventStore;
import com.health.agent.platform.persistence.TurnEventStore;
import com.health.agent.platform.persistence.JdbcSessionRepository;
import com.health.agent.platform.persistence.SessionRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 持久化装配：默认 JDBC，连不上即启动失败不降级；mode=memory 为显式调试开关。
 */
@Configuration
public class PersistenceConfig {

    @Bean
    public SessionRepository sessionRepository(JdbcTemplate jdbc,
                                               @Value("${ha.persistence.mode:jdbc}") String mode) {
        return memory(mode) ? new InMemorySessionRepository() : new JdbcSessionRepository(jdbc);
    }

    @Bean
    public FactLedger factLedger(JdbcTemplate jdbc, PlatformTransactionManager txManager,
                                 @Value("${ha.persistence.mode:jdbc}") String mode) {
        return memory(mode)
                ? new InMemoryFactLedger()
                : new JdbcFactLedger(jdbc, new TransactionTemplate(txManager));
    }

    @Bean
    public ContradictionStore contradictionStore(JdbcTemplate jdbc,
                                                 @Value("${ha.persistence.mode:jdbc}") String mode) {
        return memory(mode) ? new InMemoryContradictionStore() : new JdbcContradictionStore(jdbc);
    }

    @Bean
    public HabitStore habitStore(JdbcTemplate jdbc,
                                 @Value("${ha.persistence.mode:jdbc}") String mode) {
        return memory(mode) ? new InMemoryHabitStore() : new JdbcHabitStore(jdbc);
    }

    @Bean
    public TurnEventStore turnEventStore(JdbcTemplate jdbc,
                                         @Value("${ha.persistence.mode:jdbc}") String mode) {
        return memory(mode) ? new InMemoryTurnEventStore() : new JdbcTurnEventStore(jdbc);
    }

    @Bean
    public FeedbackRepository feedbackRepository(JdbcTemplate jdbc,
                                                 @Value("${ha.persistence.mode:jdbc}") String mode) {
        return memory(mode) ? new InMemoryFeedbackRepository() : new JdbcFeedbackRepository(jdbc);
    }

    static boolean memory(String mode) {
        return "memory".equalsIgnoreCase(mode);
    }
}
