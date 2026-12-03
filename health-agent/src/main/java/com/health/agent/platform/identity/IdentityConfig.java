package com.health.agent.platform.identity;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 认人的装配。生产只有一个实现：问 user-service。
 */
@Configuration
public class IdentityConfig {

    @Bean
    public IdentityPort identityPort(@Value("${ha.identity.base-url:http://localhost:8082}") String baseUrl) {
        return new HttpIdentityPort(baseUrl);
    }

    @Bean
    public RequestIdentity requestIdentity(IdentityPort identities) {
        return new RequestIdentity(identities);
    }
}
