package com.health.user.mail;

import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

/**
 * QQ 邮箱 SMTP 发信（smtp.qq.com:465，SSL）。
 *
 * <p>演示阶段用个人邮箱：发件人是个人地址、进垃圾箱的概率不低。上线前必须换成有域名与 SPF/DKIM 的通道。
 */
public class SmtpMailGateway implements MailGateway {

    static final String CODE_SUBJECT = "健康管家验证码";

    private final JavaMailSender sender;
    private final String from;

    public SmtpMailGateway(JavaMailSender sender, String from) {
        this.sender = sender;
        this.from = from;
    }

    @Override
    public void sendVerificationCode(String email, String code) {
        send(email, CODE_SUBJECT,
                "你的验证码是 " + code + "，5 分钟内有效。\n\n不是你本人操作就不用管这封信，验证码会自己过期。");
    }

    @Override
    public void sendAccountExists(String email) {
        send(email, "这个邮箱已经有账号了",
                "你想注册的邮箱已经有一个健康管家账号，直接去登录就行。\n\n"
                        + "忘了密码可以用邮箱验证码重设，账号和以前的健康记录都还在。");
    }

    private void send(String to, String subject, String text) {
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(to);
        message.setSubject(subject);
        message.setText(text);
        sender.send(message);
    }
}
