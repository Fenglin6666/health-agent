package com.health.user;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 服务能不能自己起来——start.bat 等的就是这个 200。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"ha.persistence.mode=memory", "ha.mail.mode=memory"})
class BootAndHealthTest {

    @Autowired
    private TestRestTemplate rest;

    @Test
    void healthReturns200() {
        assertThat(rest.getForEntity("/health", String.class).getStatusCode())
                .isEqualTo(HttpStatus.OK);
    }
}
