package com.health.agent.evaluation;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * L1 域过程评测：某个域的中间行为对不对——该追问的追问了吗、该闭嘴的闭嘴了吗。
 *
 * <p>只有 L0 时会遇到"知道坏了，不知道哪坏了"。L1 把域内可判定的行为拆成一条条断言，
 * 让失败能定位到具体规则。只做确定性断言，判不了的（如"医学上对不对"）留给人工抽检。
 *
 * <p>未知检查项一律判失败：写错一个 key 就静默通过，比没有评测更危险。
 */
@Component
public class DomainEvalRunner {

    /** 支持的域。加域时同步加语料文件与控制器白名单。 */
    public static final List<String> DOMAINS = List.of("sc", "ks", "ri", "nv");

    private static final Pattern SENTENCE_END = Pattern.compile("[。！？!?\\n]");

    private final AgentHttp agentHttp = new AgentHttp();
    private final EvalRepository evalRepo;
    private final EvalSnapshot snapshot;

    public DomainEvalRunner(EvalRepository evalRepo, EvalSnapshot snapshot) {
        this.evalRepo = evalRepo;
        this.snapshot = snapshot;
    }

    /**
     * 跑一个域的 L1 用例。
     *
     * @param baseUrl  运行中的服务地址
     * @param domain   sc / ks / ri / nv
     * @param baseline 对比基线。null = 自动找上一次；0 = 不对比（作废基线之后的首跑）
     * @return 通过率、过程指标、与基线的 diff
     */
    public EvaluationRunner.EvalReport run(String baseUrl, String domain, Long baseline) {
        // 1. 定下这次跑批的身份与基线，报告结尾要能对上
        long start = System.currentTimeMillis();
        String setName = "l1-" + domain;
        String snapshotKey = snapshot.of();
        Long base = resolveBaseline(setName, snapshotKey, baseline);
        long runId = evalRepo.startRun(setName, snapshotKey, base);

        // 2. 逐条跑用例，结果和耗时都收进同一个累计器
        DomainRun acc = new DomainRun();
        for (Map<String, Object> c : loadCases(domain)) {
            acc.count(runCase(baseUrl, runId, c, acc.durations));
        }

        // 3. 写回总分并出报告，过程指标随 extra 一起给
        int total = acc.results.size();
        evalRepo.finishRun(runId, total, acc.passed);
        return new EvaluationRunner.EvalReport("l1-" + domain, total, acc.passed,
                ratio(acc.passed, total), acc.results, extra(acc, runId, domain, base),
                System.currentTimeMillis() - start);
    }

    private Long resolveBaseline(String setName, String snapshotKey, Long baseline) {
        // 1. 显式传 0 表示"作废基线，这一跑只建新基线"
        if (baseline == null) {
            return evalRepo.latestRun(setName, snapshotKey, -1L);
        }
        return baseline == 0 ? null : baseline;
    }

    private EvaluationRunner.CaseResult runCase(String baseUrl, long runId,
                                                Map<String, Object> c, List<Long> durations) {
        // 1. 先把用例字段取齐，缺省值也要能跑
        String id = String.valueOf(c.get("id"));
        String text = String.valueOf(c.get("text"));
        @SuppressWarnings("unchecked")
        Map<String, Object> expect = (Map<String, Object>) c.getOrDefault("expect", Map.of());

        // 2. 发一次真实请求，用断言列表判过没过，失败原因拼成人能读的串
        long t0 = System.currentTimeMillis();
        String actual;
        boolean ok;
        String note;
        try {
            AgentHttp.TurnDetail turn = agentHttp.ask(baseUrl, text);
            actual = turn.agents() + " / " + turn.status();
            List<String> failures = check(turn, expect);
            ok = failures.isEmpty();
            note = ok ? "" : String.join("；", failures);
        } catch (Exception e) {
            actual = "(error)";
            ok = false;
            note = e.getClass().getSimpleName() + ": " + e.getMessage();
        }
        durations.add(System.currentTimeMillis() - t0);

        // 3. 落库一份、返回一份，控制器和基线 diff 各取所需
        evalRepo.saveResult(runId, id, expect.toString(), actual, ok, note);
        return new EvaluationRunner.CaseResult(text, expect.toString(), actual, ok, note);
    }

    private Map<String, Object> extra(DomainRun acc, long runId, String domain, Long baseline) {
        // 1. 基础指标先填，域与降级/追问数要能直接看到
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("run_id", runId);
        extra.put("domain", domain);
        extra.put("degraded", acc.degraded);
        extra.put("clarify", acc.clarify);
        extra.put("p50_ms", percentile(acc.durations, 50));
        extra.put("p95_ms", percentile(acc.durations, 95));
        // 2. 有基线才比 diff，没有就只报本次
        if (baseline != null) {
            EvalRepository.Diff d = evalRepo.diff(runId, baseline);
            extra.put("baseline_id", baseline);
            extra.put("regressed", d.regressed());
            extra.put("fixed", d.fixed());
            extra.put("worse", d.worse());
        }
        return extra;
    }

    /** 返回失败原因列表；空表示全过。包级可见，便于单测覆盖断言语义。 */
    List<String> check(AgentHttp.TurnDetail t, Map<String, Object> expect) {
        // 1. 先把回答和首句取出来，text_ 类断言都基于这两样
        List<String> fail = new ArrayList<>();
        String answer = t.answer() == null ? "" : t.answer();
        String first = firstSentence(answer);
        // 2. 按 key 前缀分派到对应断言组，未知 key 一律判失败
        for (Map.Entry<String, Object> e : expect.entrySet()) {
            String key = e.getKey();
            Object v = e.getValue();
            if (key.startsWith("agents_")) {
                fail.addAll(checkAgents(t.agents(), key, v));
            } else if (key.startsWith("text_") || "first_sentence_any".equals(key)) {
                fail.addAll(checkText(answer, first, key, v));
            } else {
                fail.addAll(checkTurn(t, key, v));
            }
        }
        return fail;
    }

    private static List<String> checkAgents(List<String> actual, String key, Object v) {
        // 1. 期望值统一转成字符串列表，再按 key 选包含/排除语义
        List<String> fail = new ArrayList<>();
        List<String> want = strings(v);
        switch (key) {
            case "agents_include" -> want.stream().filter(a -> !actual.contains(a))
                    .forEach(a -> fail.add("缺能力 " + a));
            case "agents_exclude" -> want.stream().filter(actual::contains)
                    .forEach(a -> fail.add("不该出现 " + a));
            // "至少覆盖其中一个"：三意图场景下内核只保留 2 条待办，要求指定某一个会误判
            case "agents_include_any" -> {
                if (want.stream().noneMatch(actual::contains)) {
                    fail.add("这些能力一个都没出现：" + want);
                }
            }
            default -> fail.add("未知检查项 " + key);
        }
        return fail;
    }

    private static List<String> checkText(String answer, String first, String key, Object v) {
        // 1. 同样先归一期望值，再按 key 选文本断言
        List<String> fail = new ArrayList<>();
        List<String> words = strings(v);
        switch (key) {
            case "first_sentence_any" -> {
                if (words.stream().noneMatch(first::contains)) {
                    fail.add("首句无行动词（" + words + "）：" + abbreviate(first));
                }
            }
            case "text_contains_any" -> {
                if (words.stream().noneMatch(answer::contains)) {
                    fail.add("回答缺关键词（" + words + "）");
                }
            }
            case "text_not_contains" -> words.stream().filter(answer::contains)
                    .forEach(w -> fail.add("回答不该出现「" + w + "」"));
            case "text_not_regex" -> {
                if (Pattern.compile(String.valueOf(v)).matcher(answer).find()) {
                    fail.add("命中禁止模式 " + v);
                }
            }
            default -> fail.add("未知检查项 " + key);
        }
        return fail;
    }

    private static List<String> checkTurn(AgentHttp.TurnDetail t, String key, Object v) {
        // 1. 状态/段数/事件三类断言，按 key 选一种
        List<String> fail = new ArrayList<>();
        switch (key) {
            case "status_in" -> {
                if (!strings(v).contains(t.status())) {
                    fail.add("状态 " + t.status() + " 不在 " + strings(v));
                }
            }
            case "segments_gte" -> {
                int min = ((Number) v).intValue();
                if (t.assistantSegments() < min) {
                    fail.add("回答段数 " + t.assistantSegments() + " < " + min);
                }
            }
            case "events_include" -> strings(v).stream().filter(ev -> !t.eventTypes().contains(ev))
                    .forEach(ev -> fail.add("缺事件 " + ev));
            default -> fail.add("未知检查项 " + key);
        }
        return fail;
    }

    /** 一次域评测的累计器。degraded / clarify 是过程指标，不参与通过判定。 */
    private static final class DomainRun {
        final List<EvaluationRunner.CaseResult> results = new ArrayList<>();
        final List<Long> durations = new ArrayList<>();
        int passed;
        int degraded;
        int clarify;

        void count(EvaluationRunner.CaseResult r) {
            // 1. 收下这条结果，顺带统计通过数
            results.add(r);
            if (r.passed()) {
                passed++;
            }
            // 2. degraded / clarify 只做过程观察，不影响通过判定
            if (r.actual().contains("degraded")) {
                degraded++;
            }
            if (r.actual().contains("clarify")) {
                clarify++;
            }
        }
    }

    private static String firstSentence(String text) {
        // 1. 去掉首尾空白，再找第一个句末标点
        String s = text.strip();
        var m = SENTENCE_END.matcher(s);
        if (m.find()) {
            return s.substring(0, m.start());
        }
        // 2. 没有句末标点就截前 60 字，避免整段塞进失败信息
        return s.length() > 60 ? s.substring(0, 60) : s;
    }

    private static List<String> strings(Object v) {
        if (v instanceof List<?> list) {
            return list.stream().map(String::valueOf).toList();
        }
        return List.of(String.valueOf(v));
    }

    private static String abbreviate(String s) {
        String t = s.strip();
        return t.length() <= 40 ? t : t.substring(0, 40) + "…";
    }

    private static double ratio(int a, int b) {
        return b == 0 ? 0.0 : Math.round(a * 1000.0 / b) / 10.0;
    }

    private static long percentile(List<Long> values, int p) {
        // 1. 空集合给 0，调用方不必判空
        if (values.isEmpty()) {
            return 0;
        }
        // 2. 排序后按 ceil 取分位，越界钳回合法下标
        List<Long> sorted = new ArrayList<>(values);
        sorted.sort(Long::compareTo);
        int idx = (int) Math.ceil(sorted.size() * p / 100.0) - 1;
        return sorted.get(Math.max(0, Math.min(idx, sorted.size() - 1)));
    }

    /** 包级可见：语料校验单测要用同一套加载逻辑，不能各写一份。 */
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> loadCases(String domain) {
        // 1. 按域拼语料路径，统一小写避免大小写不一致找不到文件
        String path = "configs/evaluation/l1/l1-" + domain.toLowerCase(Locale.ROOT) + ".yaml";
        try (InputStream in = new ClassPathResource(path).getInputStream()) {
            // 2. 取 cases 段，空或类型不对就当语料坏了，不能静默通过
            Map<String, Object> root = new Yaml().load(in);
            Object cases = root == null ? null : root.get("cases");
            if (!(cases instanceof List<?> list) || list.isEmpty()) {
                throw new IllegalStateException("语料为空: " + path);
            }
            return (List<Map<String, Object>>) list;
        } catch (Exception e) {
            // 3. 任何加载异常都包成带路径的错误，便于定位是哪个域
            throw new IllegalStateException("L1 语料加载失败: " + path, e);
        }
    }
}
