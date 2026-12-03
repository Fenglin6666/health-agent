package com.health.agent.execute;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.health.agent.kernel.api.Decision;
import com.health.agent.kernel.api.KernelResult;
import com.health.agent.kernel.api.RunBudget;
import com.health.agent.kernel.domain.Session;
import com.health.agent.kernel.infra.KernelListener;
import com.health.agent.kernel.infra.ToolResult;
import com.health.agent.memory.DigestBuilder;
import com.health.agent.platform.SessionStore;
import com.health.agent.platform.config.AgentProperties;
import com.health.agent.platform.persistence.TurnEvent;
import com.health.agent.platform.persistence.TurnEventStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 一轮对话的编排器：从入口 agent 开始，沿交接链跑到有人给出回答。
 *
 * <p>一轮 = 一个或多个 agent span（允许交接，所以 agent 比 turn 更细）；
 * 预算按一轮算而不是按 agent 算，否则每交一次手延迟就翻一倍。
 */
@Component
public class AgentRuntime {

    private static final Logger log = LoggerFactory.getLogger(AgentRuntime.class);

    /** 没有 activeAgent 时的入口。 */
    private static final String ENTRY = "manager";

    private final ExecuteAgents agents;
    private final SessionStore sessions;
    private final DigestBuilder digestBuilder;
    private final TurnEventStore events;
    private final AgentProperties props;
    private final ObjectMapper mapper;

    public AgentRuntime(ExecuteAgents agents, SessionStore sessions, DigestBuilder digestBuilder,
                        TurnEventStore events, AgentProperties props, ObjectMapper mapper) {
        this.agents = agents;
        this.sessions = sessions;
        this.digestBuilder = digestBuilder;
        this.events = events;
        this.props = props;
        this.mapper = mapper;
    }

    /** 事件出口：SSE 只关心"现在交给谁了"，不关心每一步的细节。 */
    @FunctionalInterface
    public interface EventSink {
        void emit(String type, Map<String, Object> data);
    }

    public record TurnResult(KernelResult last, String finalAgent, int handoffs, int steps) {}

    /**
     * 跑完一轮：交给谁、跑多久、记什么；token 由调用方写出去。
     * @param extraContext 额外上下文（例如红旗提示），拼在画像后面；没有传空串
     * @param onToken      流式出口
     * @param sink         事件出口
     * @return 末次结果 + 停在谁身上 + 交接次数 + 消耗步数
     */
    public TurnResult run(Session session, String extraContext, Consumer<String> onToken, EventSink sink) {
        // 1. 建本轮状态，起点是上一轮的持有者而不是 Manager
        TurnCtx ctx = openTurn(session, extraContext, sink);
        // 2. 预算没耗完就一直跑，每次跑一个 agent 的一步
        while (!ctx.budget.exhausted()) {
            KernelResult result = step(ctx, onToken, sink);
            // 3. 这一步给了明确结局（回答/追问/降级）就收尾，否则继续交给下一个人
            TurnResult exit = afterStep(ctx, result, sink);
            if (exit != null) {
                return exit;
            }
        }
        // 4. 预算耗尽也要给结局，并说清是卡住了还是答了一半
        return exhausted(ctx);
    }

    /** 开一轮：建状态、记 turn_start、拼画像。起点是上一轮的持有者，不是 Manager。 */
    private TurnCtx openTurn(Session session, String extraContext, EventSink sink) {
        // 1. 一轮的预算、事件流、画像在这里一次定死，后面不再改
        int turn = session.turnCount();
        TurnCtx ctx = new TurnCtx(session,
                new EventLog(session.id(), turn, events, mapper),
                RunBudget.of(props.turnMaxSteps(), props.deadlineMs()),
                digestOf(session, extraContext));
        // 2. 从上一轮停在谁身上接着跑，用户连续追问时不必重新过一遍 Manager
        ctx.current = resumeAgent(session);
        boolean resumed = !ENTRY.equals(ctx.current);
        // 3. 起点先落库再广播，前端据此渲染"谁在回答"
        ctx.log.append("turn_start", ctx.current, Map.of("turn", turn, "resumed", resumed));
        sink.emit("agent", Map.of("agent", ctx.current, "turn", turn, "resumed", resumed));
        return ctx;
    }

    /** 患者画像 + 本轮额外上下文。额外上下文为空时原样返回画像。 */
    private String digestOf(Session session, String extraContext) {
        // 1. 画像先取出来，没有额外上下文时它就是全部；匿名没有画像
        String digest = session.memoryOwner().map(digestBuilder::build).orElse("");
        // 2. 红旗提示这类额外信息拼在画像后面，让 agent 先看人再看警报
        if (extraContext == null || extraContext.isBlank()) {
            return digest;
        }
        return digest.isBlank() ? extraContext : digest + "\n" + extraContext;
    }

    /** 跑一个 agent 的一步，扣预算，记首尾事件。步数至少记 1，免得零步的 agent 不计入预算。 */
    private KernelResult step(TurnCtx ctx, Consumer<String> onToken, EventSink sink) {
        // 1. 开跑前记一笔，事后才知道这一步是谁发起的、第几次交接
        ctx.log.append("agent_start", ctx.current, Map.of("handoffs", ctx.handoffs));
        KernelResult result = agents.run(ctx.current, new ExecuteAgents.RunInput(
                ctx.session, ctx.digest, onToken, ctx.budget, listener(ctx.log, sink)));
        // 2. 步数至少记 1：零步的 agent 也占了一次调度，不扣预算会无限跑
        int steps = Math.max(1, result.steps());
        ctx.spent += steps;
        ctx.budget = ctx.budget.spend(steps);
        // 3. 收尾事件带上结局类型和实际步数，复盘时用来对齐预算
        ctx.log.append("agent_end", ctx.current, Map.of("kind", result.kind().name(), "steps", steps));
        return result;
    }

    /** 按决策类型分派。返回非 null 表示这一轮到此结束，null 表示继续跑。 */
    private TurnResult afterStep(TurnCtx ctx, KernelResult result, EventSink sink) {
        return switch (result.kind()) {
            case ROUTE, HANDOFF -> {
                route(ctx, result, sink);
                yield null;
            }
            case CLARIFY -> clarify(ctx, result, sink);
            case ANSWER -> answer(ctx, result, sink);
            case DEGRADED -> degraded(ctx, result, sink);
        };
    }

    /** ROUTE 与 HANDOFF 走同一条路径：校验目标、记事件、切人。两套逻辑迟早会走偏。 */
    private void route(TurnCtx ctx, KernelResult result, EventSink sink) {
        // 1. 两种决策的字段名不同，先归一化成 target + reason
        boolean isRoute = result.kind() == KernelResult.Kind.ROUTE;
        String target = isRoute ? result.route().target() : result.handoff().target();
        String reason = isRoute ? result.route().intent() : result.handoff().reason();

        // 2. 目标不存在就退回给模型自己改，替它猜一个等于静默降级
        if (!agents.has(target)) {
            rejectTarget(ctx, target, sink);
            return;
        }
        // 3. 交接计数、落库、广播一起做，少一件前端或复盘就对不上
        ctx.handoffs++;
        ctx.log.append(isRoute ? "route" : "handoff", ctx.current,
                Map.of("to", target, "reason", reason == null ? "" : reason));
        sink.emit("handoff", Map.of("from", ctx.current, "to", target));
        // 4. Manager 拆出来的其他诉求先排队，等主诉求答完再处理
        if (isRoute) {
            planRemaining(ctx, result.route().remaining(), target, sink);
        }
        // 5. 最后才切人，前面任何一步失败都不该改变当前持有者
        switchTo(ctx, target, reason == null || reason.isBlank() ? "" : "｜原因：" + reason);
    }

    /** 目标不存在时喂回历史让模型自己改，不替它猜——猜错等于静默降级。 */
    private void rejectTarget(TurnCtx ctx, String target, EventSink sink) {
        // 1. 把可选目标一起报回去，模型才知道能改成谁
        String error = "target 不存在：" + target
                + "（可选：" + String.join(", ", agents.targets()) + "）";
        // 2. 落库并喂回历史，模型下一轮能看到这条错误
        ctx.log.append("handoff_rejected", ctx.current, Map.of("target", target, "error", error));
        ctx.session.observe(ToolResult.error("handoff", error));
        // 3. 广播给前端，运维能看出是模型写错了名字
        sink.emit("handoff_rejected", Map.of("from", ctx.current, "target", target));
    }

    /** Manager 拆出来的其他诉求排队，等主诉求答完再处理。无效的直接丢，留着只会变成一次无效交接。 */
    private void planRemaining(TurnCtx ctx, List<Decision.Intent> remaining, String mainTarget, EventSink sink) {
        // 1. 只留有效诉求：没写目标、目标就是当前、目标不存在的都会变成一次无效交接
        List<String> planned = new ArrayList<>();
        for (Decision.Intent it : remaining) {
            if (it.target().isEmpty() || it.target().equals(mainTarget) || !agents.has(it.target())) {
                continue;
            }
            ctx.pending.add(it);
            planned.add(it.target() + "：" + it.intent());
        }
        // 2. 排上了才广播，空计划不值得让前端画一条线
        if (!planned.isEmpty()) {
            ctx.log.append("plan", ctx.current, Map.of("remaining", planned));
            sink.emit("plan", Map.of("remaining", planned));
        }
    }

    /** 切到下一个人。交接要写进对话历史，否则接手的人看不到上一个 agent 的判断。 */
    private void switchTo(TurnCtx ctx, String target, String note) {
        // 1. 交接写进对话历史，接手的人才知道上一个人为什么走
        ctx.session.observe(ToolResult.ok("handoff",
                "【交接】" + ctx.current + " → " + target + note, 0L));
        // 2. 内存和库都改，只改一处会让重启后回到旧 agent
        ctx.current = target;
        ctx.session.activeAgent(target);
        sessions.updateActiveAgent(ctx.session);
    }

    /** 追问收尾。剩下的诉求写进历史，用户补充完信息后下一轮还能接上。 */
    private TurnResult clarify(TurnCtx ctx, KernelResult result, EventSink sink) {
        // 1. 追问内容先落库，复盘时能看到到底问了什么
        ctx.log.append("clarify", ctx.current, Map.of("text", safe(result.text())));
        // 2. 没办完的诉求写进历史，用户补充完信息后下一轮还能接上
        if (!ctx.pending.isEmpty()) {
            List<String> left = pendingLabels(ctx.pending);
            ctx.session.observe(ToolResult.ok("pending",
                    "【未处理】这句话里还有这些诉求没办：" + String.join("；", left)
                            + "。用户回答完上面的问题后，如果这些还没解决，请处理或交接。"
                            + "如果用户已经换了话题，忽略这条。", 0L));
            ctx.log.append("pending_kept", ctx.current, Map.of("remaining", left));
        }
        // 3. 追问也是一轮正常结局，和 answer 走同一个收尾
        return done(ctx, sink, result, "clarify");
    }

    /** 主诉求答完。还有别的诉求就接着跑，没有就收尾。 */
    private TurnResult answer(TurnCtx ctx, KernelResult result, EventSink sink) {
        // 1. 先记下这段是流式发出的还是兜底拼的
        ctx.log.append("answer", ctx.current, Map.of("streamed", result.streamed()));
        // 2. 没有其他诉求就是真收尾
        Decision.Intent next = nextPending(ctx.pending, ctx.current);
        if (next == null) {
            return done(ctx, sink, result, "answer");
        }
        // 3. 还有诉求要接：这段必须自己落库，调用方只收最后一段
        if (result.text() != null && !result.text().isBlank()) {
            ctx.session.addAssistant(result.text(), ctx.current);
        }
        // 4. 交接事件分两个：handoff 表示换人，continue 让前端在两段回答之间加分隔
        ctx.handoffs++;
        ctx.log.append("handoff", ctx.current,
                Map.of("to", next.target(), "reason", "继续处理：" + next.intent()));
        sink.emit("handoff", Map.of("from", ctx.current, "to", next.target()));
        sink.emit("continue", Map.of("next", next.target(), "intent", next.intent()));
        // 5. 给接手的人留交接说明：已完成什么、接下来做什么
        ctx.session.observe(ToolResult.ok("handoff",
                "【交接】" + ctx.current + " → " + next.target()
                        + "｜已完成：" + ctx.current + " 负责的部分"
                        + "｜接下来：" + next.intent(), 0L));
        // 6. 切人并同步库，下一段回答由新的 agent 接着出
        ctx.current = next.target();
        ctx.session.activeAgent(ctx.current);
        sessions.updateActiveAgent(ctx.session);
        return null;
    }

    private TurnResult degraded(TurnCtx ctx, KernelResult result, EventSink sink) {
        // 1. 记下降级原因，降级率高说明上游一直没通
        ctx.log.append("degraded", ctx.current, Map.of("reason", safe(result.text())));
        // 2. 降级也是结局，走同一个收尾
        return done(ctx, sink, result, "degraded");
    }

    /** 预算耗尽。区分"真卡住"和"答了一半还有剩下的"——后者不该说没找到答案。 */
    private TurnResult exhausted(TurnCtx ctx) {
        // 1. 还有排队诉求就说明答了一半，状态要和彻底卡住分开
        boolean partial = !ctx.pending.isEmpty();
        List<String> left = ctx.pending.stream().map(Decision.Intent::intent).toList();
        // 2. 落库带上剩余诉求，运维能看出是哪一条拖垮了预算
        ctx.log.append("turn_end", ctx.current,
                Map.of("status", partial ? "partial_done" : "budget_exhausted",
                        "handoffs", ctx.handoffs, "steps", ctx.spent, "remaining", left));
        // 3. 返回降级结果，让上层用同一套出口写给用户
        return new TurnResult(
                KernelResult.degraded(partial ? "partial_done" : "max_steps_reached",
                        ctx.spent, props.deadlineMs()),
                ctx.current, ctx.handoffs, ctx.spent);
    }

    /** 统一收尾：写 turn_end 再返回。出口走同一处，避免漏记。 */
    private TurnResult done(TurnCtx ctx, EventSink sink, KernelResult result, String status) {
        // 1. 落库 + 广播，前端据此关闭"正在输入"
        ctx.log.append("turn_end", ctx.current,
                Map.of("status", status, "handoffs", ctx.handoffs, "steps", ctx.spent));
        sink.emit("turn_end", Map.of("status", status, "agent", ctx.current));
        // 2. 把停在谁身上一起返回，调用方要写回会话
        return new TurnResult(result, ctx.current, ctx.handoffs, ctx.spent);
    }

    /** 取下一条待办，跳过三种无效项：没写目标的、目标就是当前 agent 的、目标不存在的。 */
    private Decision.Intent nextPending(Deque<Decision.Intent> queue, String current) {
        // 1. 逐条弹，弹掉的无效项不再回队，避免下一轮又撞一次
        while (!queue.isEmpty()) {
            Decision.Intent it = queue.poll();
            if (it.target().isEmpty() || it.target().equals(current) || !agents.has(it.target())) {
                continue;
            }
            return it;
        }
        return null;
    }

    private static List<String> pendingLabels(Deque<Decision.Intent> queue) {
        // 1. 拼成"目标：诉求"，写进历史后接手的人能看懂还剩什么
        return queue.stream().map(it -> it.target() + "：" + it.intent()).toList();
    }

    /** 上一轮的持有者，校验过才用。库里可能留着已经下线的 agent 名。 */
    private String resumeAgent(Session session) {
        // 1. 库里存的可能是已下线的名字，校验不过就退回入口
        String active = session.activeAgent();
        if (active != null && !active.isBlank() && agents.has(active)) {
            return active;
        }
        return ENTRY;
    }

    /** 把内核的每一步落成事件。只有消息没有事件，回答错了没法复盘。 */
    private KernelListener listener(EventLog log, EventSink sink) {
        return new KernelListener() {
            @Override
            public void onStep(String agent, int step, Decision decision, long elapsedMs) {
                // 1. 记决策类型和耗时，模型变慢时能定位到具体哪一步
                log.append("llm", agent, Map.of(
                        "step", step,
                        "decision", decision.getClass().getSimpleName().replace("Decision$", ""),
                        "elapsed_ms", elapsedMs));
            }

            @Override
            public void onToolStart(String agent, String toolName, Map<String, Object> args) {
                // 1. 参数一起记，工具报错时不用去翻模型输出
                log.append("tool_start", agent, Map.of("name", toolName, "args", args));
            }

            @Override
            public void onToolEnd(String agent, ToolResult result) {
                // 1. 成败与错误信息落库，这是排查"回答为什么不对"的第一手材料
                log.append("tool_end", agent, Map.of(
                        "name", result.toolName(),
                        "ok", result.ok(),
                        "error", result.error() == null ? "" : result.error()));
                // 2. 前端只关心成没成，错误细节留在库里
                sink.emit("tool", Map.of("name", result.toolName(), "ok", result.ok()));
            }
        };
    }

    private static String safe(String s) {
        // 1. Map.of 不收 null，空文本统一成空串
        return s == null ? "" : s;
    }

    /** 一轮的可变状态。拆方法后靠它传递，避免每个方法收六七个参数。 */
    private static final class TurnCtx {
        final Session session;
        final EventLog log;
        final String digest;
        final Deque<Decision.Intent> pending = new ArrayDeque<>();
        String current;
        RunBudget budget;
        int handoffs;
        int spent;

        TurnCtx(Session session, EventLog log, RunBudget budget, String digest) {
            this.session = session;
            this.log = log;
            this.budget = budget;
            this.digest = digest;
        }
    }

    /** 事件写入器。seq 在一轮内自增、跨轮重置，按 (turn, seq) 排序就是完整时间线。 */
    private static final class EventLog {
        private final String sessionId;
        private final int turn;
        private final TurnEventStore store;
        private final ObjectMapper mapper;
        private int seq;

        EventLog(String sessionId, int turn, TurnEventStore store, ObjectMapper mapper) {
            this.sessionId = sessionId;
            this.turn = turn;
            this.store = store;
            this.mapper = mapper;
        }

        /** 写失败不抛：用户正在等回答，审计记录写不进去不该让这一轮崩掉。 */
        void append(String type, String agent, Map<String, Object> detail) {
            // 1. 复制一份再序列化，调用方的 Map 可能是不可变集合
            Map<String, Object> payload = new LinkedHashMap<>(detail);
            String json;
            // 2. 序列化失败退回 toString，审计记录宁可难看也不能缺
            try {
                json = mapper.writeValueAsString(payload);
            } catch (Exception e) {
                json = String.valueOf(payload);
            }
            // 3. 落库时带上自增序号，保证同一轮内可排序
            store.append(TurnEvent.of(sessionId, turn, ++seq, type, agent, json, 0));
        }
    }
}
