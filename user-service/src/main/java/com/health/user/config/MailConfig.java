package com.health.user.config;

import com.health.user.mail.ConsoleMailGateway;
import com.health.user.mail.InMemoryMailGateway;
import com.health.user.mail.MailGateway;
import com.health.user.mail.SmtpMailGateway;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.mail.javamail.JavaMailSender;

/**
 * 发信装配。console 给本地开发抄验证码，memory 给单测取验证码，smtp 才真的发出去。
 */
@Configuration
public class MailConfig {

    /**
     * @param from      发件地址；只有 smtp 模式需要，其它模式留空即可
     * @param javaMailSender 由 spring.mail.* 自动配置；console / memory 模式下拿不到也不该影响启动
     */
    @Bean
    public MailGateway mailGateway(@Value("${ha.mail.mode:console}") String mode,
                                   @Value("${ha.mail.from:}") String from,
                                   ObjectProvider<JavaMailSender> javaMailSender) {
        return switch (mode.trim().toLowerCase()) {
            case "memory" -> new InMemoryMailGateway();
            case "console" -> new ConsoleMailGateway();
            case "smtp" -> smtp(from, javaMailSender.getIfAvailable());
            // 不认识的取值直接失败：静默退回控制台会把验证码打进线上日志
            default -> throw new IllegalStateException(
                    "ha.mail.mode 只支持 console / memory / smtp，当前是 " + mode);
        };
    }

    private static MailGateway smtp(String from, JavaMailSender sender) {
        // 缺发件人时直接失败：否则第一封信在运行时才炸，而且错在"发不出去"而不是"配置没给"
        if (from == null || from.isBlank()) {
            throw new IllegalStateException("ha.mail.mode=smtp 时必须配置 HA_MAIL_FROM（QQ 邮箱地址）");
        }
        if (sender == null) {
            throw new IllegalStateException("ha.mail.mode=smtp 时需要 spring.mail.host（默认 smtp.qq.com）");
        }
        return new SmtpMailGateway(sender, from);
    }
}
