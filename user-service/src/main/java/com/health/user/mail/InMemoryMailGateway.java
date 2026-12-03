package com.health.user.mail;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * 单测用：信留在内存里，测试可以把验证码取出来。绝不连 smtp。
 */
public class InMemoryMailGateway implements MailGateway {

    /** 一封已发出的信；body 对验证码信就是那 6 位数字。 */
    public record SentMail(String email, Kind kind, String body) {
        public enum Kind { VERIFICATION_CODE, ACCOUNT_EXISTS }
    }

    private final List<SentMail> sent = new ArrayList<>();

    @Override
    public synchronized void sendVerificationCode(String email, String code) {
        sent.add(new SentMail(email, SentMail.Kind.VERIFICATION_CODE, code));
    }

    @Override
    public synchronized void sendAccountExists(String email) {
        sent.add(new SentMail(email, SentMail.Kind.ACCOUNT_EXISTS, ""));
    }

    /** 该邮箱最近一封验证码信里的验证码；没有就空。 */
    public synchronized Optional<String> lastCodeFor(String email) {
        for (int i = sent.size() - 1; i >= 0; i--) {
            SentMail m = sent.get(i);
            if (m.email().equals(email) && m.kind() == SentMail.Kind.VERIFICATION_CODE) {
                return Optional.of(m.body());
            }
        }
        return Optional.empty();
    }

    public synchronized List<SentMail> all() {
        return List.copyOf(sent);
    }

    public synchronized void clear() {
        sent.clear();
    }
}
