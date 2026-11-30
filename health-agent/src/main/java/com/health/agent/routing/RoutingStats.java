package com.health.agent.routing;

import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.LongAdder;

/**
 * 路由统计：统计有多少消息被挡在模型之外，以及模型最终判成了什么。
 */
@Component
public class RoutingStats {

    private final Map<String, LongAdder> counts = new ConcurrentHashMap<>();

    public void inc(String key) {
        counts.computeIfAbsent(key, k -> new LongAdder()).increment();
    }

    public Map<String, Long> snapshot() {
        // 1. 固定输出这些键，前端拿到的结构不随实际计数变化
        Map<String, Long> out = new LinkedHashMap<>();
        for (String key : new String[]{
                "redflag", "greeting", "off_topic",
                "manager_route", "manager_clarify", "manager_answer", "manager_degraded"}) {
            out.put(key, count(key));
        }
        // 2. 返回快照，调用方遍历时不受并发写入影响
        return out;
    }

    private long count(String key) {
        LongAdder adder = counts.get(key);
        return adder == null ? 0 : adder.sum();
    }
}
