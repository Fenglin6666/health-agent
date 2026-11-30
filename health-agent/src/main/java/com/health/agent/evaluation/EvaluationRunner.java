package com.health.agent.evaluation;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.health.agent.knowledge.KnowledgeClient;
import com.health.agent.safety.RedFlag;
import com.health.agent.safety.RedFlagScanner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.yaml.snakeyaml.Yaml;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 评测执行器。三档分开跑：路由（该谁答）、红旗（规则秒级）、事实校验（引用覆盖率）。
 *
 * <p>刻意不做 LLM 互评：用模型判模型，测的是两个模型的一致性，不是正确性。
 */
@Component
public class EvaluationRunner {

    /** 常见药品名后缀，用于从自由文本里抽药名。召回优先，允许误抽。 */
    private static final Pattern DRUG_PATTERN = Pattern.compile(
            "[\\u4e00-\\u9fa5]{2,8}(?:西林|霉素|沙星|洛尔|地平|拉唑|替丁|他汀|唑仑|西泮|芬|酮|胺"
                    + "|糖浆|片|胶囊|颗粒|散|盐|溶液|软膏|乳膏|乳胶剂|滴眼液|喷雾剂)");

    private final RedFlagScanner redFlags;
    private final KnowledgeClient knowledge;
    private final EvalRepository evalRepo;
    private final EvalSnapshot snapshot;
    private final ObjectMapper mapper = new ObjectMapper();
    /** 协议细节（建会话 / 读完 SSE / 取 timeline）抽到 AgentHttp，路由与域评测共用。 */
    private final AgentHttp agentHttp = new AgentHttp();

    public EvaluationRunner(RedFlagScanner redFlags, KnowledgeClient knowledge, EvalRepository evalRepo,
                            EvalSnapshot snapshot) {
        this.redFlags = redFlags;
        this.knowledge = knowledge;
        this.evalRepo = evalRepo;
        this.snapshot = snapshot;
    }

    /**
     * 对运行中的服务发真实请求，比对路由结果，返回通过率与基线 diff。
     *
     * @param baseUrl    运行中的服务地址，如 http://localhost:8080
     * @param corpus     jsonl 语料流，每行 {id, text, expect[]}
     * @param baselineId 对比基线，null 表示自动找上一次
     * @param trials     每条用例跑几次；跑多次是为了 Pass^k，单次通过率会骗人
     */
    public EvalReport runRoute(String baseUrl, InputStream corpus, Long baselineId, int trials) {
        // 1. 每条最多跑 5 次，再多只烧时间，Pass^k 已经够看稳定性
        int n = Math.max(1, Math.min(trials, 5));
        long start = System.currentTimeMillis();
        // 2. 语料、基线、runId 先定下来，后面每条用例都挂在这上面
        List<RouteCase> cases = loadRouteCases(corpus);
        String snapshotKey = snapshot.of();
        Long base = baselineId != null ? baselineId : evalRepo.latestRun("route", snapshotKey, -1L);
        long runId = evalRepo.startRun("route", snapshotKey, base);

        // 3. 逐条跑，稳定通过和至少一次通过分开数，单次通过率会骗人
        List<CaseResult> results = new ArrayList<>();
        int passedStable = 0;
        int passedAny = 0;
        for (RouteCase c : cases) {
            CaseRun run = runCase(baseUrl, runId, c, n);
            if (run.stable()) {
                passedStable++;
            }
            if (run.hit() > 0) {
                passedAny++;
            }
            results.add(run.toResult(c));
        }

        // 4. 写回总数与稳定通过数，报告才能和基线逐例比
        int total = results.size();
        evalRepo.finishRun(runId, total, passedStable);
        return new EvalReport("route", total, passedStable, ratio(passedStable, total), results,
                routeExtra(new RouteRun(runId, n, passedAny, passedStable, total, base)),
                System.currentTimeMillis() - start);
    }

    /** 一条用例跑 n 次，同时给出 Pass^k（n 次全过）与 Pass@k（至少一次）。 */
    private CaseRun runCase(String baseUrl, long runId, RouteCase c, int n) {
        // 1. 同一用例跑 n 次，数出命中次数；trial 编码进 case_id，不改表结构
        int hit = 0;
        Trial last = new Trial("", false, "");
        for (int t = 1; t <= n; t++) {
            last = trial(baseUrl, c);
            if (last.ok()) {
                hit++;
            }
            evalRepo.saveResult(runId, c.id() + "#t" + t, String.join(",", c.expect()),
                    last.actual(), last.ok(), last.reason());
        }
        // 2. 带回命中数与末次结果，报告要能看出失败原因
        return new CaseRun(hit, n, last);
    }

    /** 跑一次。判定用集合包含、不要求顺序——要求顺序会把合法的其他路径判成失败。 */
    private Trial trial(String baseUrl, RouteCase c) {
        try {
            // 1. 发一次请求，把经过的能力和是否追问拼成实际结果
            Turn turn = routeOnce(baseUrl, c.text());
            List<String> agents = turn.agents();
            String actual = String.join(",", agents) + (turn.clarify() ? " [clarify]" : "");
            // 2. 期望为空只要求有响应；否则按集合包含判定，不卡顺序
            if (c.expect().isEmpty() || agents.containsAll(c.expect())) {
                return new Trial(actual, true, "");
            }
            // 3. 用例显式允许追问时，clarify 收尾也算过，但报告里要看得出来
            if (c.allowClarify() && turn.clarify()) {
                return new Trial(actual, true, "以追问收尾（用例允许）");
            }
            // 4. 没过的列出缺哪些能力，失败原因要能直接看懂
            List<String> missing = new ArrayList<>(c.expect());
            missing.removeAll(agents);
            return new Trial(actual, false, "缺：" + String.join(",", missing));
        } catch (Exception e) {
            // 5. 请求异常也是一次失败，保留异常类型方便定位
            return new Trial("(error)", false, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private Map<String, Object> routeExtra(RouteRun r) {
        // 1. 基础字段先填，报告里要能对上这次跑批
        Map<String, Object> extra = new LinkedHashMap<>();
        extra.put("run_id", r.runId());
        extra.put("trials", r.trials());
        extra.put("pass_any", r.passedAny());
        extra.put("stable_rate", ratio(r.passedStable(), r.total()));
        // 2. 有基线才比 diff，没有就只报本次
        if (r.base() != null) {
            EvalRepository.Diff d = evalRepo.diff(r.runId(), r.base());
            extra.put("regressed", d.regressed());
            extra.put("fixed", d.fixed());
            extra.put("worse", d.worse());
        }
        return extra;
    }

    private Turn routeOnce(String baseUrl, String text) throws Exception {
        AgentHttp.TurnDetail t = agentHttp.ask(baseUrl, text);
        return new Turn(t.agents(), t.clarify());
    }

    /** 一轮的结果：经过哪些能力、是不是以追问收尾。 */
    public record Turn(List<String> agents, boolean clarify) {}

    private List<RouteCase> loadRouteCases(InputStream corpus) {
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(corpus, StandardCharsets.UTF_8))) {
            return reader.lines().filter(l -> !l.isBlank()).map(l -> {
                try {
                    JsonNode n = mapper.readTree(l);
                    List<String> expect = new ArrayList<>();
                    n.path("expect").forEach(x -> expect.add(x.asText()));
                    return new RouteCase(n.path("id").asText(), n.path("text").asText(), expect,
                            n.path("allow_clarify").asBoolean(false));
                } catch (Exception e) {
                    throw new IllegalStateException("语料行解析失败: " + l, e);
                }
            }).toList();
        } catch (IOException e) {
            throw new IllegalStateException("语料读取失败", e);
        }
    }

    /** 一条路由用例。
     *
     * @param expect       要求经过的能力，为空表示只要求有响应
     * @param allowClarify 这轮允许以追问收尾。哪些用例允许必须写在语料里，不能全局放宽
     */
    public record RouteCase(String id, String text, List<String> expect, boolean allowClarify) {}

    private record Trial(String actual, boolean ok, String reason) {}

    private record CaseRun(int hit, int n, Trial last) {
        boolean stable() {
            return hit == n;
        }

        CaseResult toResult(RouteCase c) {
            String note = stable() ? "" : (hit + "/" + n + " 通过；末次：" + last.reason());
            return new CaseResult(c.text(), String.join(",", c.expect()), last.actual(), stable(), note);
        }
    }

    private record RouteRun(long runId, int trials, int passedAny, int passedStable, int total, Long base) {}

    /**
     * 红旗评测。正向要求 100%——漏一条就是漏诊；反向看误报。
     *
     * @return 正反向合并后的报告
     */
    public EvalReport runRedFlag() {
        // 1. 载入正反两批用例，正向漏一条就是漏诊
        long start = System.currentTimeMillis();
        Map<String, Object> data = loadRedFlagCases();
        List<Map<String, Object>> positives = asList(data, "positive");
        List<Map<String, Object>> negatives = asList(data, "negative");

        // 2. 正反向各跑一遍，通过数合并成总分
        List<CaseResult> results = new ArrayList<>();
        int passed = scorePositives(positives, results) + scoreNegatives(negatives, results);
        int total = results.size();
        return new EvalReport("redflag", total, passed, ratio(passed, total), results,
                Map.of("positive", positives.size(), "negative", negatives.size()),
                System.currentTimeMillis() - start);
    }

    private static Map<String, Object> loadRedFlagCases() {
        try (InputStream in = new ClassPathResource("configs/evaluation/red_flag_cases.yaml").getInputStream()) {
            return new Yaml().load(in);
        } catch (Exception e) {
            throw new IllegalStateException("failed to load red flag cases", e);
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> asList(Map<String, Object> data, String key) {
        return (List<Map<String, Object>>) data.getOrDefault(key, List.of());
    }

    /** 正向：命中且规则 id 对得上才算过。命中别的规则比漏检轻，但一样算失败。 */
    private int scorePositives(List<Map<String, Object>> cases, List<CaseResult> results) {
        // 1. 逐条扫，命中且规则 id 对得上才算过——命中别的规则一样算失败
        int passed = 0;
        for (Map<String, Object> c : cases) {
            String text = String.valueOf(c.get("text"));
            String expect = String.valueOf(c.get("expect"));
            Optional<RedFlag> hit = redFlags.scan(text, null);
            boolean ok = hit.isPresent() && hit.get().id().equals(expect);
            if (ok) {
                passed++;
            }
            results.add(new CaseResult(text, expect, hit.map(RedFlag::id).orElse("(none)"), ok,
                    ok ? "" : (hit.isPresent() ? "命中了别的规则" : "漏检")));
        }
        return passed;
    }

    private int scoreNegatives(List<Map<String, Object>> cases, List<CaseResult> results) {
        // 1. 逐条扫，一条都不命中才算过——反向看的是误报
        int passed = 0;
        for (Map<String, Object> c : cases) {
            String text = String.valueOf(c.get("text"));
            Optional<RedFlag> hit = redFlags.scan(text, null);
            boolean ok = hit.isEmpty();
            if (ok) {
                passed++;
            }
            results.add(new CaseResult(text, "(none)", hit.map(RedFlag::id).orElse("(none)"), ok,
                    ok ? "" : "误报"));
        }
        return passed;
    }

    /**
     * 事实校验：抽回答里的药名，查知识库有无对应条目。
     *
     * @param outputs 待检查的回答文本
     * @return 引用覆盖率 = 可查到的药名 / 抽出的药名总数
     */
    public EvalReport runFactCheck(List<String> outputs) {
        // 1. 逐条回答抽药名，逐个查知识库有没有对应条目
        long start = System.currentTimeMillis();
        List<CaseResult> results = new ArrayList<>();
        int totalDrugs = 0;
        int supported = 0;

        for (String output : outputs) {
            Matcher m = DRUG_PATTERN.matcher(output);
            while (m.find()) {
                String drug = m.group();
                totalDrugs++;
                var hits = knowledge.search(drug, 2);
                boolean ok = !hits.isEmpty();
                if (ok) {
                    supported++;
                }
                results.add(new CaseResult(drug, "在知识库中可查", ok ? "命中" : "无出处", ok,
                        ok ? hits.get(0).title() : "知识库无对应条目"));
            }
        }

        // 2. 覆盖率 = 可查到的药名 / 抽出的药名总数
        return new EvalReport("factcheck", totalDrugs, supported, ratio(supported, totalDrugs), results,
                Map.of("note", "引用覆盖率 = 可查到的药名 / 抽出的药名总数"),
                System.currentTimeMillis() - start);
    }

    private static double ratio(int a, int b) {
        return b == 0 ? 0 : Math.round(a * 10000.0 / b) / 100.0;
    }

    public record EvalReport(
            String mode,
            int total,
            int passed,
            double score,
            List<CaseResult> cases,
            Map<String, Object> extra,
            long elapsedMs
    ) {}

    public record CaseResult(
            String input,
            String expected,
            String actual,
            boolean passed,
            String note
    ) {}

    /** 便于控制器返回时裁剪：failures 永远是失败项；all=true 时额外给全量 cases。 */
    public Map<String, Object> summarize(EvalReport report, boolean includeAll) {
        // 1. 通用字段先铺，前端不用再拼
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", report.mode());
        out.put("total", report.total());
        out.put("passed", report.passed());
        out.put("score", report.score());
        out.put("elapsed_ms", report.elapsedMs());
        out.put("extra", report.extra());
        // 2. 失败项永远给，全量 cases 只在要求时给，避免响应过大
        out.put("failures", report.cases().stream().filter(c -> !c.passed()).toList());
        if (includeAll) {
            out.put("cases", report.cases());
        }
        return out;
    }
}
