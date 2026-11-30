package com.health.agent.kernel.infra;

import com.health.agent.kernel.api.Decision;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 轻量 trace：每次决策一条 span，用于延迟归因与成本归因。
 *
 * <p>不引 OpenTelemetry：单机项目，先把结构化日志跑通，需要时再换实现。
 */
public class Tracer {

    private static final Logger log = LoggerFactory.getLogger(Tracer.class);

    private final List<Span> spans = new CopyOnWriteArrayList<>();

    public void record(Span span) {
        spans.add(span);
        log.debug("trace agent={} step={} type={} elapsed={}ms tokens={}",
                span.agent(), span.step(), span.type(), span.elapsedMs(), span.tokens());
    }

    /** 不带 token 计数的快捷入口（工具调用没有 token 消耗）。 */
    public void record(String agent, int step, Decision decision, long elapsedMs) {
        record(Span.of(agent, step, decision, elapsedMs));
    }

    public List<Span> spans() {
        return List.copyOf(spans);
    }

    public long totalElapsedMs() {
        return spans.stream().mapToLong(Span::elapsedMs).sum();
    }

    public int totalTokens() {
        return spans.stream().mapToInt(Span::tokens).sum();
    }

    public void clear() {
        spans.clear();
    }

    public record Span(String agent, int step, String type, long elapsedMs, int tokens) {

        /** 用决策对象建 span，type 取决策类名。 */
        public static Span of(String agent, int step, Decision decision, long elapsedMs) {
            return new Span(agent, step, decision.getClass().getSimpleName(), elapsedMs, 0);
        }

        public Span withTokens(int tokens) {
            return new Span(agent, step, type, elapsedMs, tokens);
        }
    }
}
