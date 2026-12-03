package com.health.user.mail;

/**
 * 发信出口。验证码与"你已经有账号"都从这里出去，换真实通道只改实现。
 */
public interface MailGateway {

    /** 发一封带 6 位验证码的信。 */
    void sendVerificationCode(String email, String code);

    /** 对已注册的邮箱发"你已经有账号，去登录"，用来解释为什么对方没收到注册码。 */
    void sendAccountExists(String email);
}
