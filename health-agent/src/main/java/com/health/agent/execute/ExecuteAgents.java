package com.health.agent.execute;

import com.health.agent.kernel.api.AgentConfig;
import com.health.agent.kernel.api.KernelResult;
import com.health.agent.kernel.api.RunBudget;
import com.health.agent.kernel.app.AgentKernel;
import com.health.agent.kernel.domain.Session;
import com.health.agent.kernel.infra.KernelListener;
import com.health.agent.llm.LlmProperties;
import com.health.agent.platform.config.AgentProperties;
import com.health.agent.platform.config.PromptLoader;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * 所有 execute agent 的统一入口：单内核多配置——五个能力不是五个类，而是五份 prompt + 五组工具。
 *
 * <p>加一个能力 = 加一个 prompt 文件，不改内核、不改路由。prompt 路径固定为
 * {@code prompts/execute/{target}.v1.md}，文件名就是 target，省掉一层映射配置。
 */
@Component
public class ExecuteAgents {

    private static final Logger log = LoggerFactory.getLogger(ExecuteAgents.class);

    /**
     * target → 工具清单。这张表就是"系统有哪几个 agent"的唯一来源。
     *
     * <p>每个 agent 必须带一件别人没有的工具，否则它只是"另一段 prompt + 同一批工具"，
     * 带来的只有一次额外路由判断。药品信息是 pharma 独占的——给 doctor 挂 drug_info 会让它
     * 在本地库没命中时卡在原地，而不是交接出去。
     */
    private static final Map<String, List<String>> TOOLS = Map.of(
            // manager 是链上第一个节点：不绑工具，只做一次判断然后交出控制权
            "manager", List.of(),
            // daily_context 给 doctor：护理建议离不开"现在什么季节、今天冷不冷"
            "doctor", List.of("knowledge_search", "health_record", "daily_context"),
            "pharma", List.of("drug_info", "web_search", "health_record"),
            "report", List.of("lab_reference", "knowledge_search", "health_record"),
            "care", List.of("find_care")
    );

    /** target → 一句话职责。交接判断靠"这件事该谁做"，只给目标名模型不一定对得上。 */
    private static final Map<String, String> ROLE = Map.of(
            "manager", "入口分流，判断该交给谁",
            "doctor", "症状与疾病判断、护理与作息建议、要不要就医",
            "pharma", "具体药品的用法、副作用、相互作用",
            "report", "化验单与检查指标解读",
            "care", "挂什么科、附近医院和药店、去哪看");

    private final AgentKernel kernel;
    private final PromptLoader prompts;
    private final String model;
    private final String managerModel;
    private final AgentProperties agentProps;

    public ExecuteAgents(AgentKernel kernel, PromptLoader prompts, LlmProperties props, AgentProperties agentProps) {
        this.kernel = kernel;
        this.prompts = prompts;
        this.model = props.modelExecute();
        this.managerModel = props.modelManager();
        this.agentProps = agentProps;
    }

    /**
     * 启动自检：每个 target 都必须有对应提示词。
     *
     * <p>把"运行时兜底"换成"启动即失败"：原来 prompt 缺失时静默退到通用科普 prompt，
     * 用户问的是问诊、拿到的是科普口吻，只有一行 WARN。配置错误降级成"能跑但答错"，比启动失败危险得多。
     */
    @PostConstruct
    void verifyPrompts() {
        // 1. 注册表里每个 target 都要能加载到提示词，缺一个就启动失败
        for (String target : TOOLS.keySet()) {
            String path = promptPath(target);
            try {
                prompts.load(path);
            } catch (IllegalStateException e) {
                // 2. 不退回通用 prompt：配置错误降级成"能跑但答错"，比启动失败危险得多
                throw new IllegalStateException(
                        "agent '" + target + "' 缺少提示词 " + path
                                + "。加 agent 必须同时加 prompt，不允许运行时兜底。", e);
            }
        }
        // 3. 全过了才打这行，看到它就说明五个 agent 都齐了
        log.info("agent 注册表就绪：{}", TOOLS.keySet());
    }

    /** 目标是否存在。交接前必须先问这一句，不要让不存在的 target 走进内核。 */
    public boolean has(String target) {
        return target != null && TOOLS.containsKey(target);
    }

    /** 全部可用目标，排序后返回。错误提示里要给模型看。 */
    public List<String> targets() {
        return TOOLS.keySet().stream().sorted().toList();
    }

    public KernelResult run(String target, Session session, String digest) {
        return run(target, session, digest, token -> { });
    }

    /** 带流式出口：回答边生成边交给调用方写 SSE。 */
    public KernelResult run(String target, Session session, String digest, Consumer<String> onToken) {
        // 1. 按 target 取工具、模型、提示词，拼成一份内核配置
        AgentConfig config = configFor(target, session, digest);
        // 2. 先记下持有者，中途失败时前端仍能知道停在哪
        session.activeAgent(target);
        // 3. 交给内核跑，token 直接流出去
        return kernel.run(config, session, onToken);
    }

    /** 带预算与步骤回调。编排层用它，预算跨 agent 共享。参数收成对象——这里本来有六个。 */
    public KernelResult run(String target, RunInput input) {
        // 1. 配置只跟 target 和本轮上下文有关，与预算无关
        AgentConfig config = configFor(target, input.session(), input.digest());
        // 2. 记下持有者，交接链靠它续上
        input.session().activeAgent(target);
        // 3. 预算和监听器由编排层传入，内核只负责花
        return kernel.run(config, input.session(), input.onToken(), input.budget(), input.listener());
    }

    /** 一次运行的全部输入。 */
    public record RunInput(Session session, String digest, Consumer<String> onToken,
                           RunBudget budget, KernelListener listener) {}

    private AgentConfig configFor(String target, Session session, String digest) {
        // 1. 先查注册表，查不到就抛——不猜、不兜底
        List<String> tools = TOOLS.get(target);
        if (tools == null) {
            // 不猜、不兜底：Manager 吐了不在表里的 target，给任何默认能力都会把错误变成一次看起来正常的回答
            throw new IllegalStateException(
                    "未知 target '" + target + "'，可用的有 " + TOOLS.keySet()
                            + "。检查 Manager 的路由输出与 TOOLS 是否一致。");
        }
        // 2. 路由是分类任务用快模型，执行用强模型
        String chosen = "manager".equals(target) ? managerModel : model;
        // 3. 提示词填参数、步数上限、时间护栏一起带上
        return AgentConfig.of(target, fillPrompt(target, session, digest), chosen)
                .withTools(tools)
                // 单轮任务的步数上限，不是会话轮次——会话不限轮次，这里限的是一次输入内部的循环
                .withMaxSteps(agentProps.maxStepsFor(target))
                // 时间护栏，不是延迟目标：多步检索本来就慢，硬杀只会让用户看到 timeout
                .withDeadlineMs(agentProps.deadlineMs());
    }

    private String fillPrompt(String target, Session session, String digest) {
        return PromptLoader.fill(prompts.load(promptPath(target)), Map.of(
                "digest", digest == null ? "" : digest,
                "location", formatLocation(session),
                "turn_hint", turnHint(session),
                "handoff_targets", handoffTargets(target)));
    }

    /** 可交接目标从注册表来，并把自己排除——模型看不到"自己"就不会自交接，白烧一步预算。 */
    private static String handoffTargets(String target) {
        return TOOLS.keySet().stream()
                .sorted()
                .filter(t -> !t.equals(target))
                .map(t -> "- `" + t + "`：" + ROLE.getOrDefault(t, ""))
                .collect(Collectors.joining("\n"));
    }

    private static String promptPath(String target) {
        // manager 的提示词在 prompts/manager/ 下，其余在 prompts/execute/ 下。唯一一处路径例外
        return "manager".equals(target)
                ? "prompts/manager/system.v1.md"
                : "prompts/execute/" + target + ".v1.md";
    }

    /**
     * 首轮要求。写在 prompt 里的通用规则模型会"看情况执行"，但"本轮要求"这种针对当前这条
     * 消息的指令几乎不会被忽略——越接近"这一次要做什么"，越有效。
     */
    private static String turnHint(Session session) {
        if (session.turnCount() > 1) {
            return "";
        }
        return """
                ## 本轮要求（这是用户的第一句话，信息很少）

                回答必须包含这四部分，顺序不限但都要有：
                1. 现在最可能的方向（哪怕只能说出"最常见的几类是……"）
                2. 要不要用药，或者为什么现在先不用
                3. 什么情况必须就医（具体红线）
                4. 一个问题

                只问一句、什么都不给，是最差的回答方式。
                """;
    }

    /** 把会话里的坐标渲染成 prompt 片段。用户设过一次就不该再问第二遍。 */
    private static String formatLocation(Session session) {
        // 1. 两个坐标缺一不可，只有一个也用不了
        Object lat = session.attributes().get("lat");
        Object lng = session.attributes().get("lng");
        if (lat == null || lng == null) {
            return "";
        }
        // 2. 坐标系要写明，否则模型可能按 WGS-84 理解，偏出去几百米
        return "纬度 " + lat + "，经度 " + lng + "（高德坐标系 GCJ-02）。可直接查询附近地点。";
    }
}
