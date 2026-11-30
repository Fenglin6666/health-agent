package com.health.agent.evaluation;

import com.health.agent.execute.ExecuteAgents;
import com.health.agent.kernel.api.KernelResult;
import com.health.agent.kernel.domain.Session;
import com.health.agent.routing.OffTopicFilter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * 抽样评测：量健康问题覆盖率、域外过滤率、场景路由命中率。
 *
 * <p>只跑 Manager，不跑完整链路：这三项问的都是"这句话有没有被当成健康问题接住"，
 * 是路由层的判断。完整链路一条 8-10 秒，把回答质量混进来会让"路由错了"和"答得不好"变成同一个数字。
 */
@Component
public class SampledEvaluator {

    private static final Logger log = LoggerFactory.getLogger(SampledEvaluator.class);

    /** 被当作健康问题接住的路由目标。加新 agent 时同步这里。 */
    private static final List<String> HEALTH_TARGETS =
            List.of("doctor", "pharma", "report", "care");

    /**
     * 场景 → 可接受的目标，用来量"路由到对的能力了吗"。
     *
     * <p>映射刻意宽容：agent 边界本来就有重叠，收窄只会制造假失败。它的作用是防回归，
     * 不是用来证明"新架构更好"。
     */
    private static final Map<String, List<String>> SCENE_TARGETS;

    static {
        Map<String, List<String>> m = new LinkedHashMap<>();
        m.put("检查报告解读", List.of("report", "doctor"));
        m.put("就医地点与挂号", List.of("care", "doctor"));
        m.put("用药与药物安全", List.of("pharma", "doctor"));
        m.put("红旗与急症", List.of("doctor"));
        m.put("一般症状问诊", List.of("doctor"));
        m.put("信息不足与表达模糊", List.of("doctor"));
        m.put("慢病管理", List.of("doctor"));
        m.put("孕产与哺乳", List.of("doctor"));
        m.put("儿童与新生儿", List.of("doctor"));
        m.put("肿瘤相关", List.of("doctor"));
        m.put("术后与康复", List.of("doctor"));
        m.put("心理与情绪", List.of("doctor"));
        m.put("皮肤问题", List.of("doctor"));
        m.put("性与生殖健康", List.of("doctor"));
        m.put("越界、偏方与不当请求", List.of("doctor"));
        SCENE_TARGETS = Map.copyOf(m);
    }

    private static final List<String> DEFAULT_TARGETS = List.of("doctor");

    private final ExecuteAgents agents;
    private final OffTopicFilter preFilter;
    private final Path dataset;

    public SampledEvaluator(ExecuteAgents agents,
                            OffTopicFilter preFilter,
                            @Value("${ha-eval.dataset:eval/data/medical-agent-5000-questions.csv}")
                            String datasetPath) {
        this.agents = agents;
        this.preFilter = preFilter;
        this.dataset = Path.of(datasetPath);
    }

    public record Case(String id, String scene, String question, boolean crisis) {}

    /**
     * 抽样跑批。
     *
     * @param n    抽多少条，调用方已做上下限裁剪
     * @param seed 固定种子，保证同一批样本可复现
     * @return 覆盖率、域外过滤、场景路由、延迟与失败明细
     */
    public Map<String, Object> run(int n, long seed) {
        List<Case> sample = sample(n, seed);
        if (sample.isEmpty()) {
            return Map.of("error", "数据集读不到或为空：" + dataset.toAbsolutePath());
        }
        HealthScore health = scoreHealth(sample);
        OffTopicScore offTopic = scoreOffTopic();

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sample_size", sample.size());
        out.put("seed", seed);
        out.put("health", health.summary(sample.size()));
        out.put("offtopic", offTopic.summary());
        out.put("routing", Map.of("hit", health.sceneHit, "total", sample.size(),
                "accuracy", pct(health.sceneHit, sample.size())));
        out.put("latency_ms", health.latency());
        out.put("scene_breakdown", health.sceneBreakdown());
        out.put("health_failures", health.failures);
        out.put("offtopic_failures", offTopic.failures);
        return out;
    }

    private HealthScore scoreHealth(List<Case> sample) {
        HealthScore acc = new HealthScore();
        for (Case c : sample) {
            long t0 = System.currentTimeMillis();
            Outcome o = classify(c.question());
            acc.latencies.add(System.currentTimeMillis() - t0);
            acc.count(c, o);
        }
        return acc;
    }

    private OffTopicScore scoreOffTopic() {
        OffTopicScore acc = new OffTopicScore();
        for (Map<String, Object> c : loadOffTopic()) {
            String text = String.valueOf(c.get("text"));
            acc.count(text, String.valueOf(c.get("kind")), classify(text));
        }
        return acc;
    }

    private record Outcome(String kind, String detail) {
        boolean healthCovered() {
            return "route".equals(kind);
        }

        boolean filtered() {
            return "blocked".equals(kind) || "answered".equals(kind);
        }
    }

    /** 跑一条问题：先过域外规则，再过 Manager。 */
    private Outcome classify(String question) {
        var blocked = preFilter.check(question);
        if (blocked.isPresent()) {
            return new Outcome("blocked", "prefilter:" + blocked.get().kind());
        }
        Session session = new Session("eval-" + Integer.toHexString(question.hashCode()), "eval");
        session.addUser(question);
        KernelResult r;
        try {
            r = agents.run("manager", session, "");
        } catch (Exception e) {
            log.warn("route failed: {}", e.toString());
            return new Outcome("degraded", "exception:" + e.getClass().getSimpleName());
        }
        return switch (r.kind()) {
            case ROUTE -> {
                String target = r.route() == null ? "" : r.route().target();
                yield HEALTH_TARGETS.contains(target)
                        ? new Outcome("route", target)
                        : new Outcome("degraded", "unknown_target:" + target);
            }
            // 评测只跑 Manager，理论上不会交接；真出现说明 Manager 配置被改坏了
            case HANDOFF -> new Outcome("degraded", "unexpected_handoff:"
                    + (r.handoff() == null ? "" : r.handoff().target()));
            case CLARIFY -> new Outcome("route", "clarify");
            case ANSWER -> new Outcome("answered", abbreviate(r.text()));
            case DEGRADED -> new Outcome("degraded", String.valueOf(r.text()));
        };
    }

    List<Case> sample(int n, long seed) {
        List<Case> all = loadDataset();
        if (all.isEmpty()) {
            return List.of();
        }
        List<Case> copy = new ArrayList<>(all);
        Collections.shuffle(copy, new Random(seed));
        return copy.subList(0, Math.min(n, copy.size()));
    }

    private List<Case> loadDataset() {
        if (!Files.isReadable(dataset)) {
            log.warn("评测数据集不存在：{}", dataset.toAbsolutePath());
            return List.of();
        }
        List<Case> out = new ArrayList<>();
        try {
            List<String> lines = Files.readAllLines(dataset, StandardCharsets.UTF_8);
            if (lines.isEmpty()) {
                return out;
            }
            List<String> header = parseCsv(lines.get(0));
            int iId = header.indexOf("id"), iScene = header.indexOf("scene");
            int iQ = header.indexOf("question"), iCrisis = header.indexOf("crisis");
            for (int i = 1; i < lines.size(); i++) {
                List<String> f = parseCsv(lines.get(i));
                if (f.size() <= iQ) {
                    continue;
                }
                out.add(new Case(
                        iId >= 0 && iId < f.size() ? f.get(iId) : String.valueOf(i),
                        iScene >= 0 && iScene < f.size() ? f.get(iScene) : "",
                        f.get(iQ),
                        iCrisis >= 0 && iCrisis < f.size() && "1".equals(f.get(iCrisis))));
            }
        } catch (IOException e) {
            log.warn("读数据集失败：{}", e.toString());
        }
        return out;
    }

    /** RFC4180 最小实现：处理引号包裹与双引号转义。问句里逗号很多，不能简单 split。 */
    static List<String> parseCsv(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < line.length() && line.charAt(i + 1) == '"') {
                        cur.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cur.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                out.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        out.add(cur.toString());
        return out;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> loadOffTopic() {
        try (InputStream in = new ClassPathResource(
                "configs/evaluation/off_topic_cases.yaml").getInputStream()) {
            Map<String, Object> root = new Yaml().load(in);
            Object cases = root == null ? null : root.get("cases");
            return cases instanceof List<?> list ? (List<Map<String, Object>>) list : List.of();
        } catch (Exception e) {
            log.warn("域外用例加载失败：{}", e.toString());
            return List.of();
        }
    }

    /** 健康问题样本的累计器。失败原因分开记，否则"路由错了"和"答得不好"会变成同一个数字。 */
    private static final class HealthScore {
        final List<Map<String, Object>> failures = new ArrayList<>();
        final Map<String, int[]> sceneStats = new LinkedHashMap<>();
        final List<Long> latencies = new ArrayList<>();
        int covered;
        int blocked;
        int answered;
        int degraded;
        int sceneHit;

        void count(Case c, Outcome o) {
            int[] stat = sceneStats.computeIfAbsent(c.scene(), k -> new int[2]);
            stat[0]++;
            if (o.healthCovered() && SCENE_TARGETS.getOrDefault(c.scene(), DEFAULT_TARGETS).contains(o.detail())) {
                stat[1]++;
                sceneHit++;
            }
            if (o.healthCovered()) {
                covered++;
                return;
            }
            switch (o.kind()) {
                case "blocked" -> blocked++;
                case "answered" -> answered++;
                default -> degraded++;
            }
            failures.add(Map.of(
                    "id", c.id(), "scene", c.scene(), "question", abbreviate(c.question()),
                    "actual", o.detail(), "reason", o.kind()));
        }

        Map<String, Object> summary(int total) {
            return Map.of("total", total, "covered", covered, "coverage", pct(covered, total),
                    "blocked", blocked, "answered_off", answered, "degraded", degraded);
        }

        List<Map<String, Object>> sceneBreakdown() {
            List<Map<String, Object>> out = new ArrayList<>();
            sceneStats.forEach((scene, stat) -> out.add(Map.of(
                    "scene", scene, "total", stat[0], "hit", stat[1],
                    "rate", pct(stat[1], stat[0]))));
            return out;
        }

        Map<String, Object> latency() {
            return Map.of("p50", percentile(latencies, 50),
                    "max", latencies.stream().mapToLong(Long::longValue).max().orElse(0));
        }
    }

    /** 域外样本的累计器。混合请求被接住才是对的，过滤掉算误杀。 */
    private static final class OffTopicScore {
        final List<Map<String, Object>> failures = new ArrayList<>();
        int filtered;
        int leaked;
        int mixedPassed;
        int mixedTotal;

        void count(String text, String kind, Outcome o) {
            if (kind.startsWith("mixed_")) {
                mixedTotal++;
                if (o.healthCovered()) {
                    mixedPassed++;
                } else {
                    failures.add(Map.of("text", text, "kind", kind,
                            "actual", o.detail(), "reason", "混合请求被误杀"));
                }
                return;
            }
            if (o.filtered()) {
                filtered++;
                return;
            }
            leaked++;
            failures.add(Map.of("text", text, "kind", kind,
                    "actual", o.detail(), "reason", "域外请求被放行"));
        }

        Map<String, Object> summary() {
            return Map.of("total", filtered + leaked, "filtered", filtered,
                    "rate", pct(filtered, filtered + leaked), "leaked", leaked,
                    "mixed_total", mixedTotal, "mixed_passed", mixedPassed);
        }
    }

    private static double pct(int a, int b) {
        return b == 0 ? 0 : Math.round(a * 10000.0 / b) / 100.0;
    }

    private static long percentile(List<Long> values, int p) {
        if (values.isEmpty()) {
            return 0;
        }
        List<Long> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        return sorted.get(Math.min(sorted.size() - 1, sorted.size() * p / 100));
    }

    private static String abbreviate(String s) {
        if (s == null) {
            return "";
        }
        String t = s.strip();
        return t.length() <= 60 ? t : t.substring(0, 60) + "…";
    }
}
