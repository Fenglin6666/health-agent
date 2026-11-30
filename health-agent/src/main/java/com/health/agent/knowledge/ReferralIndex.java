package com.health.agent.knowledge;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 病种 → 国内强势医院参考。非官方排名，输出须注明"以医院官方为准"。
 */
@Component
public class ReferralIndex {

    public record Referral(String condition, List<String> hospitals) {}

    private final List<Map<String, Object>> items = new ArrayList<>();

    @SuppressWarnings("unchecked")
    public ReferralIndex() {
        try (InputStream in = new ClassPathResource("configs/knowledge/referral.yaml").getInputStream()) {
            Map<String, Object> root = new Yaml().load(in);
            Object list = root == null ? null : root.get("items");
            if (list instanceof List<?> l) {
                for (Object o : l) {
                    items.add((Map<String, Object>) o);
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("failed to load configs/knowledge/referral.yaml", e);
        }
    }

    /** 按症状/病名关键词匹配。命中第一个就返回——同时命中多个时先给的通常是更具体的。 */
    public Optional<Referral> match(String symptom) {
        if (symptom == null || symptom.isBlank()) {
            return Optional.empty();
        }
        for (Map<String, Object> item : items) {
            Object kws = item.get("keywords");
            if (!(kws instanceof List<?> list)) {
                continue;
            }
            for (Object k : list) {
                if (symptom.contains(String.valueOf(k))) {
                    return Optional.of(new Referral(
                            String.valueOf(item.get("condition")),
                            ((List<?>) item.get("hospitals")).stream().map(String::valueOf).toList()));
                }
            }
        }
        return Optional.empty();
    }
}
