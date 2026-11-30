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
 * 症状 → 科室 的参考表。只给建议不做决定，输出需带"通常"，模型可推翻。
 */
@Component
public class DepartmentIndex {

    private final List<String> emergencySignals = new ArrayList<>();
    private final List<Dept> departments = new ArrayList<>();

    public DepartmentIndex() {
        // 1. 启动时加载症状-科室表，读不到就起不来，避免静默给出空建议
        try (InputStream in = new ClassPathResource("configs/knowledge/departments.yaml").getInputStream()) {
            Map<String, Object> root = new Yaml().load(in);
            if (root != null) {
                // 2. 急诊信号单独存一份，匹配时优先级最高
                addAll(root.get("emergency"), emergencySignals);
                if (root.get("departments") instanceof List<?> list) {
                    // 3. 每个科室抽出名称和关键词，关键词后面用来打分
                    for (Object item : list) {
                        if (item instanceof Map<?, ?> m) {
                            List<String> keywords = new ArrayList<>();
                            addAll(m.get("keywords"), keywords);
                            departments.add(new Dept(String.valueOf(m.get("name")), keywords));
                        }
                    }
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("failed to load configs/knowledge/departments.yaml", e);
        }
    }

    /**
     * 按症状文本匹配科室。命中急诊信号时直接返回急诊科。
     *
     * <p>打分方式：命中关键词越多越靠前，同分取先出现的（表里越靠前的越常见）。
     */
    public Optional<String> suggest(String symptom) {
        // 1. 空症状没有可匹配的，直接回空
        if (symptom == null || symptom.isBlank()) {
            return Optional.empty();
        }
        String text = symptom.toLowerCase();
        // 2. 急诊信号优先于一切，命中就只推急诊科
        if (emergencySignals.stream().anyMatch(text::contains)) {
            return Optional.of("急诊科");
        }

        // 3. 关键词命中越多越靠前，同分保留先出现的（表里越靠前越常见）
        String best = null;
        int bestScore = 0;
        for (Dept d : departments) {
            int score = (int) d.keywords().stream().filter(text::contains).count();
            if (score > bestScore) {
                bestScore = score;
                best = d.name();
            }
        }
        return Optional.ofNullable(best);
    }

    private static void addAll(Object node, List<String> target) {
        // 1. 只处理列表节点，别的类型当没配置
        if (node instanceof List<?> list) {
            // 2. 转成去空白后的字符串，空项不进表
            for (Object o : list) {
                String s = String.valueOf(o).trim();
                if (!s.isEmpty()) {
                    target.add(s);
                }
            }
        }
    }

    private record Dept(String name, List<String> keywords) {}
}
