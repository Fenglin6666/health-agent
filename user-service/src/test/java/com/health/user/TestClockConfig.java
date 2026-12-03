package com.health.user;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import java.time.Instant;

/**
 * 测试里把系统时钟换成可拨的表。
 */
@TestConfiguration
public class TestClockConfig {

    @Bean
    @Primary
    public TestClock testClock() {
        return new TestClock(Instant.parse("2026-12-03T00:00:00Z"));
    }
}
