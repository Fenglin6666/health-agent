package com.health.user;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.health.user.mail.MailGateway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 收货地址：一个账号一条，改就是覆盖。
 *
 * <p>手机号和健康数据同级，所以这里额外验一条"日志里搜不到它"——不写这个断言，
 * 某天有人顺手 log 一整条请求体也不会有人发现。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"ha.persistence.mode=memory", "ha.mail.mode=memory"})
@Import(TestClockConfig.class)
class AddressTest {

    private static final String PASSWORD = "long enough";
    private static final String PHONE = "13800001234";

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
    void anAddressRoundTripsThroughSaveAndRead() {
        String token = api.registerAndGetToken("address@example.com", PASSWORD);
        Map<String, String> address = Map.of(
                "recipient", "张三",
                "phone", PHONE,
                "region", "四川省 成都市 武侯区",
                "detail", "天府大道 1 号 2 栋 3 单元 4 楼");

        assertThat(api.putAddress(token, address).getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> read = api.getAddress(token);
        assertThat(read.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(api.body(read).get("recipient").asText()).isEqualTo("张三");
        assertThat(api.body(read).get("phone").asText()).isEqualTo(PHONE);
        assertThat(api.body(read).get("region").asText()).isEqualTo("四川省 成都市 武侯区");
        assertThat(api.body(read).get("detail").asText()).isEqualTo("天府大道 1 号 2 栋 3 单元 4 楼");
    }

    @Test
    void savingASecondTimeOverwritesInsteadOfAddingARow() {
        String token = api.registerAndGetToken("moved@example.com", PASSWORD);
        api.putAddress(token, address("旧地址", PHONE));
        api.putAddress(token, address("新地址", "13900005678"));

        ResponseEntity<String> read = api.getAddress(token);

        // 同一个人几乎只有一个常用收货地：第二次保存是搬家，不是新增
        assertThat(api.body(read).get("detail").asText()).isEqualTo("新地址");
        assertThat(api.body(read).get("phone").asText()).isEqualTo("13900005678");
    }

    @Test
    void readingBeforeSavingAnythingIsNotFound() {
        String token = api.registerAndGetToken("no-address@example.com", PASSWORD);

        assertThat(api.getAddress(token).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void withoutATokenNeitherReadNorWriteWorks() {
        assertThat(api.getAddress(null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(api.putAddress(null, address("张三", PHONE)).getStatusCode())
                .isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void oneAccountsAddressIsInvisibleToAnother() {
        String mine = api.registerAndGetToken("mine@example.com", PASSWORD);
        String yours = api.registerAndGetToken("yours@example.com", PASSWORD);
        api.putAddress(mine, address("我的地址", PHONE));

        assertThat(api.getAddress(yours).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void aMissingRecipientOrABadPhoneNumberIsRejected() {
        String token = api.registerAndGetToken("invalid@example.com", PASSWORD);

        assertThat(api.putAddress(token, address("", PHONE)).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(api.putAddress(token, address("张三", "1380000")).getStatusCode())
                .isEqualTo(HttpStatus.BAD_REQUEST);
        // 校验失败不该留下半份地址
        assertThat(api.getAddress(token).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void thePhoneNumberNeverReachesTheLog() {
        String token = api.registerAndGetToken("quiet@example.com", PASSWORD);
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> captured = new ListAppender<>();
        captured.start();
        root.addAppender(captured);
        try {
            api.putAddress(token, address("张三", PHONE));
            api.getAddress(token);
        } finally {
            root.detachAppender(captured);
        }

        assertThat(captured.list).isNotEmpty();
        assertThat(captured.list)
                .as("手机号不该出现在任何一行日志里")
                .noneMatch(e -> e.getFormattedMessage().contains(PHONE));
    }

    private static Map<String, String> address(String detail, String phone) {
        return Map.of("recipient", "张三", "phone", phone, "region", "四川省 成都市", "detail", detail);
    }
}
