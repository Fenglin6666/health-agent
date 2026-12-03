package com.health.user;

import com.health.user.mail.InMemoryMailGateway;
import com.health.user.mail.MailGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 十个请求同时来要验证码，只有一个能拿到。
 *
 * <p>这条守的是"查了再写"这个缝：限流如果分成"数一数发过几封"和"写一行"两步，
 * 并发时每个请求都会数到 0，然后各写一行——60 秒冷却与每小时上限被一起绕过，
 * 结果就是有人能拿这个端点把别人的邮箱刷爆。判断与记账必须是同一个动作。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"ha.persistence.mode=memory", "ha.mail.mode=memory"})
@Import(TestClockConfig.class)
class VerificationCodeConcurrencyTest {

    private static final int CONCURRENT = 10;

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private MailGateway mail;

    private TestApi api;

    @BeforeEach
    void setUp() {
        api = new TestApi(rest, mail);
    }

    @Test
    void onlyOneOfTenConcurrentSendsGetsThrough() throws Exception {
        String email = "concurrent-send@example.com";
        CountDownLatch startLine = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        ExecutorService pool = Executors.newFixedThreadPool(CONCURRENT);

        try {
            for (int i = 0; i < CONCURRENT; i++) {
                results.add(pool.submit(() -> {
                    // 一起出发：谁先谁后不该影响"只能成一封"这个结论
                    startLine.await();
                    ResponseEntity<String> res = api.sendCode(email, "register");
                    return res.getStatusCode().value();
                }));
            }
            startLine.countDown();

            List<Integer> codes = new ArrayList<>();
            for (Future<Integer> one : results) {
                codes.add(one.get(20, TimeUnit.SECONDS));
            }

            assertThat(codes).filteredOn(code -> code == 200).hasSize(1);
            assertThat(codes).filteredOn(code -> code == 429).hasSize(CONCURRENT - 1);
        } finally {
            pool.shutdownNow();
        }

        // 信也只该发出去一封：接口回 200 却寄了十封，等于限制只管住了响应码
        long sent = ((InMemoryMailGateway) mail).all().stream()
                .filter(m -> m.email().equals(email))
                .count();
        assertThat(sent).isEqualTo(1);
    }
}
