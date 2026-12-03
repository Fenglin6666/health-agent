package com.health.user.auth;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 内存版验证码表，只在 ha.persistence.mode=memory 与单测里用。
 */
public class InMemoryVerificationCodeRepository implements VerificationCodeRepository {

    private final AtomicLong seq = new AtomicLong();
    private final List<VerificationCode> rows = new ArrayList<>();

    @Override
    public synchronized void save(VerificationCode code) {
        rows.add(new VerificationCode(seq.incrementAndGet(), code.email(), code.purpose(),
                code.codeHash(), code.createdAt(), code.expiresAt(), code.consumedAt(), code.attempts()));
    }

    @Override
    public synchronized Optional<VerificationCode> findLatestUnconsumed(String email, CodePurpose purpose) {
        for (int i = rows.size() - 1; i >= 0; i--) {
            VerificationCode c = rows.get(i);
            if (c.email().equals(email) && c.purpose() == purpose && c.consumedAt() == null) {
                return Optional.of(c);
            }
        }
        return Optional.empty();
    }

    @Override
    public synchronized int countSentSince(String email, Instant since) {
        int n = 0;
        for (VerificationCode c : rows) {
            if (c.email().equals(email) && !c.createdAt().isBefore(since)) {
                n++;
            }
        }
        return n;
    }

    @Override
    public synchronized void markConsumed(long id, Instant at) {
        mutate(id, c -> new VerificationCode(c.id(), c.email(), c.purpose(), c.codeHash(),
                c.createdAt(), c.expiresAt(), at, c.attempts()));
    }

    @Override
    public synchronized void setAttempts(long id, int attempts) {
        mutate(id, c -> new VerificationCode(c.id(), c.email(), c.purpose(), c.codeHash(),
                c.createdAt(), c.expiresAt(), c.consumedAt(), attempts));
    }

    private void mutate(long id, java.util.function.UnaryOperator<VerificationCode> change) {
        for (int i = 0; i < rows.size(); i++) {
            if (rows.get(i).id() == id) {
                rows.set(i, change.apply(rows.get(i)));
                return;
            }
        }
    }
}
