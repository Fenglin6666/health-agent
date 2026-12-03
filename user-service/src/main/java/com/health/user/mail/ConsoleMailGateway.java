package com.health.user.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 本地开发用：不发信，把验证码打到日志里直接抄。
 */
public class ConsoleMailGateway implements MailGateway {

    private static final Logger log = LoggerFactory.getLogger(ConsoleMailGateway.class);

    @Override
    public void sendVerificationCode(String email, String code) {
        // 验证码是短时一次性的，写日志是为了让开发者能本地走完注册；控制台模式不要用于线上
        log.info("[mail:console] to={} subject=验证码 code={}", email, code);
    }

    @Override
    public void sendAccountExists(String email) {
        log.info("[mail:console] to={} subject=你已经有账号，去登录", email);
    }
}
