package com.health.agent.platform.api;

import com.health.agent.evaluation.DomainEvalRunner;
import com.health.agent.evaluation.EvaluationRunner;
import com.health.agent.evaluation.SampledEvaluator;
import com.health.agent.execute.ExecuteAgents;
import com.health.agent.kernel.api.KernelResult;
import com.health.agent.kernel.domain.Session;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.web.bind.annotation.*;

import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 评测入口。手动触发，不接 CI——模型有随机性，自动跑容易误报。
 *
 * <pre>
 * curl -X POST localhost:8080/api/v1/evaluation/redflag        # 秒级，纯规则
 * curl -X POST localhost:8080/api/v1/evaluation/factcheck      # 调模型，约 15 秒
 * </pre>
 */
@RestController
@RequestMapping("/api/v1/evaluation")
public class EvaluationController {

    /** 事实校验用的探针问题：覆盖"逆向问药"这个最容易出幻觉的场景。 */
    private static final List<String> FACT_CHECK_PROBES = List.of(
            "阿莫西林怎么吃",
            "布洛芬有什么副作用",
            "奥美拉唑饭前还是饭后吃"
    );

    private final EvaluationRunner runner;
    private final DomainEvalRunner domainRunner;
    private final SampledEvaluator sampled;
    private final ExecuteAgents executeAgents;

    public EvaluationController(EvaluationRunner runner, DomainEvalRunner domainRunner,
                                SampledEvaluator sampled, ExecuteAgents executeAgents) {
        this.domainRunner = domainRunner;
        this.runner = runner;
        this.sampled = sampled;
        this.executeAgents = executeAgents;
    }

    /**
     * 抽样评测：从 5000 条真实问诊里按种子抽 n 条，跑 Manager，量路由指标。
     *
     * <p>只跑路由不跑完整链路——50 条完整对话要 8 分钟，跑不动的东西没人会跑。
     *
     * @param n    抽多少条，上限 500
     * @param seed 固定种子，保证样本可复现
     * @return 覆盖率、域外过滤、场景路由、延迟与失败明细
     */
    @PostMapping("/sample")
    public Map<String, Object> sample(@RequestParam(defaultValue = "50") int n,
                                      @RequestParam(defaultValue = "7") long seed) {
        return sampled.run(Math.max(1, Math.min(n, 500)), seed);
    }

    @PostMapping("/redflag")
    public Map<String, Object> redFlag(@RequestParam(defaultValue = "false") boolean all) {
        return runner.summarize(runner.runRedFlag(), all);
    }

    @PostMapping("/factcheck")
    public Map<String, Object> factCheck(@RequestParam(defaultValue = "false") boolean all) {
        // 1. 对每个探针问题跑一遍完整链路，收集模型的真实回答
        List<String> outputs = new ArrayList<>();
        for (String probe : FACT_CHECK_PROBES) {
            Session session = new Session("eval-" + probe.hashCode(), "eval");
            session.addUser(probe);
            KernelResult result = executeAgents.run("pharma", session, "");
            // 2. 空回答不纳入比对，否则会把"没答出来"当成一次幻觉
            if (result.text() != null && !result.text().isBlank()) {
                outputs.add(result.text());
            }
        }
        // 3. 交给 runner 做事实校验并汇总
        return runner.summarize(runner.runFactCheck(outputs), all);
    }

    /**
     * L1 域过程评测：跑某个域的全部用例，落 eval_run，与上次跑批 diff。同步接口，域越大越慢。
     *
     * @param domain   sc / ks / ri / nv，或 all 逐个域跑并汇总
     * @param baseline 对比基线，null 自动找上一次
     * @return 单域报告，或 all 时四个域的汇总表
     */
    @PostMapping("/l1")
    public Map<String, Object> l1(@RequestParam(defaultValue = "all") String domain,
                                  @RequestParam(required = false) Long baseline,
                                  @Value("${server.port:8080}") int port) {
        // 1. 拼出本机服务地址，评测用例都往这个地址发真实请求
        String baseUrl = "http://localhost:" + port;
        // 2. 指定单域时：校验域名合法后只跑这一个域
        if (!"all".equalsIgnoreCase(domain)) {
            if (!DomainEvalRunner.DOMAINS.contains(domain.toLowerCase())) {
                throw new ApiErrors.BadRequest("unknown domain: " + domain
                        + ", expected one of " + DomainEvalRunner.DOMAINS + " or all");
            }
            return runner.summarize(domainRunner.run(baseUrl, domain.toLowerCase(), baseline), true);
        }
        // 3. all：逐个域跑，汇总总用例数、通过数，单域失败不影响其他域继续跑
        List<Map<String, Object>> reports = new ArrayList<>();
        int total = 0;
        int passed = 0;
        for (String d : DomainEvalRunner.DOMAINS) {
            Map<String, Object> r = runner.summarize(domainRunner.run(baseUrl, d, baseline), true);
            reports.add(r);
            total += ((Number) r.get("total")).intValue();
            passed += ((Number) r.get("passed")).intValue();
        }
        // 4. 组装 all 模式的汇总表，得分按通过率算
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("mode", "l1-all");
        out.put("total", total);
        out.put("passed", passed);
        out.put("score", total == 0 ? 0.0 : Math.round(passed * 1000.0 / total) / 10.0);
        out.put("domains", reports);
        return out;
    }

    /**
     * 路由评测：对运行中的服务发真实请求，比对 agents 链，落 eval_run 并与基线 diff。
     *
     * @param corpus   自定义 jsonl 语料路径，null 用内置的 route_cases.jsonl
     * @param baseline 对比基线，null 自动找上一次
     * @param trials   每条用例跑几次，默认 1
     * @return 通过率、Pass@k、与基线的 diff
     */
    @PostMapping("/route")
    public Map<String, Object> route(@RequestParam(required = false) String corpus,
                                     @RequestParam(required = false) Long baseline,
                                     @RequestParam(defaultValue = "1") int trials,
                                     @Value("${server.port:8080}") int port) throws Exception {
        try (InputStream in = corpus == null || corpus.isBlank()
                ? new ClassPathResource("configs/evaluation/route_cases.jsonl").getInputStream()
                : Files.newInputStream(Path.of(corpus))) {
            // 1. 用自定义语料或内置语料，拼出本机服务地址
            String baseUrl = "http://localhost:" + port;
            // 2. 跑路由评测并汇总，语料流由 try 自动关闭
            return runner.summarize(runner.runRoute(baseUrl, in, baseline, trials), true);
        }
    }

    @GetMapping("/probes")
    public Map<String, Object> probes() {
        return Map.of("factcheck_probes", FACT_CHECK_PROBES);
    }
}
