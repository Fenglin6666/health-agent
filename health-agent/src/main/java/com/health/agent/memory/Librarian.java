package com.health.agent.memory;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.health.agent.kernel.domain.Message;
import com.health.agent.kernel.domain.Session;
import com.health.agent.kernel.infra.LlmClient;
import com.health.agent.llm.LlmProperties;
import com.health.agent.platform.config.PromptLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Optional;

/**
 * Librarian：会话结束后把对话整理成结构化事实，写入 append-only 账本，并检出矛盾。
 *
 * <p>异步：整理要调一次 LLM（1-3 秒），不能让它拖慢用户看到的响应。
 */
@Component
public class Librarian {

    private static final Logger log = LoggerFactory.getLogger(Librarian.class);

    /** 对话太短不值得抽取，省一次调用。 */
    private static final int MIN_TRANSCRIPT_CHARS = 20;

    /**
     * 只看最近几轮。全量重抽会导致同一句话被反复写入账本，
     * 而事实通常出现在用户刚说的那句话里。
     */
    private static final int WINDOW = 6;

    private final LlmClient llm;
    private final PromptLoader prompts;
    private final FactLedger ledger;
    private final ContradictionDetector detector;
    private final ContradictionStore contradictions;
    private final ObjectMapper mapper;
    private final HabitStore habits;
    private final String model;

    public Librarian(LlmClient llm, PromptLoader prompts, FactLedger ledger,
                     ContradictionDetector detector, ContradictionStore contradictions,
                     HabitStore habits, ObjectMapper mapper, LlmProperties props) {
        this.llm = llm;
        this.prompts = prompts;
        this.ledger = ledger;
        this.detector = detector;
        this.contradictions = contradictions;
        this.habits = habits;
        this.mapper = mapper;
        this.model = props.modelManager();
    }

    /** 异步整理，不阻塞调用方。失败只记日志，不影响对话。 */
    public void consolidateAsync(Session session) {
        Thread.ofVirtual().start(() -> {
            try {
                // 1. 真跑一次抽取，写完才打日志
                int n = consolidate(session);
                if (n > 0) {
                    log.info("librarian: {} facts recorded for session {}", n, session.id());
                }
            } catch (RuntimeException e) {
                // 2. 整理失败不能影响已经返回给用户的回答
                log.warn("librarian failed for session {}: {}", session.id(), e.getMessage());
            }
        });
    }

    /** 同步整理，返回写入的条数。评测和手动触发用这个。 */
    public int consolidate(Session session) {
        // 1. 匿名不落记忆：这是整个匿名开关的唯一执行点，判断本身在 OwnerKey
        Optional<String> owner = session.memoryOwner();
        if (owner.isEmpty()) {
            return 0;
        }

        // 2. 对话太短不值得抽，省一次模型调用
        String transcript = buildTranscript(session);
        if (transcript.length() < MIN_TRANSCRIPT_CHARS) {
            return 0;
        }

        // 3. 一次抽取同时要事实和习惯，提示词只读一次
        String system = prompts.load("prompts/librarian/extract.v1.md");
        String raw = llm.generate(LlmClient.LlmRequest.of(
                model, system, List.of(Message.user(transcript))));

        // 4. 习惯先写：它不查矛盾、直接覆盖，和事实互不影响
        JsonNode root = parseJson(raw);
        writeHabits(owner.get(), root.path("habits"));

        // 5. 事实要逐条比矛盾再写，所以放在习惯之后
        JsonNode facts = root.path("facts");
        if (!facts.isArray()) {
            return 0;
        }
        int written = 0;
        for (JsonNode f : facts) {
            if (recordFact(owner.get(), f)) {
                written++;
            }
        }
        // 6. 返回写入条数，调用方据此决定要不要打日志
        return written;
    }

    /** 写一条事实。先检测矛盾再写——写完再比就分不清哪条是旧的。返回是否写入。 */
    private boolean recordFact(String owner, JsonNode f) {
        // 1. 类型、key、置信度缺一不可，低于 0.6 的一律丢
        FactType type = parseType(f.path("type").asText(""));
        String key = f.path("key").asText("").trim();
        double confidence = f.path("confidence").asDouble(0.0);
        if (type == null || key.isEmpty() || confidence < 0.6) {
            return false;
        }
        String value = f.path("value").asText(key);

        // 2. 先查矛盾再写，写完再比就分不清哪条是旧的
        for (Contradiction c : detector.detect(owner, type, key, value, ledger)) {
            if (!alreadyOpen(owner, c)) {
                contradictions.save(c);
                log.info("contradiction {} {} {} -> {}", c.kind(), key, c.oldValue(), c.newValue());
            }
        }

        // 3. 账本只追加，不更新也不删除
        ledger.append(owner, type, key, value, confidence,
                f.path("evidence").asText(""), "librarian");
        return true;
    }

    /** 写习惯层。和事实不同：不查矛盾、不要求确认、直接覆盖——用户说"以后简短点"就是从现在开始。 */
    private void writeHabits(String owner, JsonNode node) {
        // 1. 模型没给习惯就直接结束，习惯层是可选的
        if (!node.isArray()) {
            return;
        }
        for (JsonNode h : node) {
            // key 走白名单：不设白名单，习惯表会长出几十个同义字段，既注入不下也没法用
            HabitStore.HabitKey key = HabitStore.HabitKey.of(h.path("key").asText(""));
            String value = h.path("value").asText("").trim();
            // 2. 白名单外的 key、空值、超长值都丢掉，习惯是要注入提示词的
            if (key == null || value.isEmpty() || value.length() > 100) {
                continue;
            }
            // 3. 直接覆盖旧值，这就是"从现在开始"
            habits.put(owner, key, value);
        }
    }

    /**
     * 同一句话被反复整理时不要重复报矛盾。
     *
     * <p>只看 key + 新值：同一个值反复出现是同一条待办，值又变了才是新问题。
     */
    private boolean alreadyOpen(String owner, Contradiction c) {
        return contradictions.open(owner).stream()
                .anyMatch(o -> o.key().equals(c.key())
                        && ContradictionDetector.normalize(o.newValue())
                        .equals(ContradictionDetector.normalize(c.newValue())));
    }

    private String buildTranscript(Session session) {
        // 1. 只取最近几轮，全量重抽会让同一句话被反复写进账本
        var all = session.messages();
        int from = Math.max(0, all.size() - WINDOW);
        // 2. 工具结果不进抽取文本，它又长又没有事实
        StringBuilder sb = new StringBuilder();
        for (Message m : all.subList(from, all.size())) {
            if (m.role() == Message.Role.USER) {
                sb.append("用户：").append(m.content()).append('\n');
            } else if (m.role() == Message.Role.ASSISTANT) {
                sb.append("助手：").append(m.content()).append('\n');
            }
        }
        // 3. 去掉尾部换行，长度阈值才准
        return sb.toString().trim();
    }

    private JsonNode parseJson(String raw) {
        try {
            // 1. 模型常在 JSON 前后带说明文字，截出第一个 { 到最后一个 }
            String s = raw == null ? "" : raw.trim();
            int l = s.indexOf('{');
            int r = s.lastIndexOf('}');
            if (l >= 0 && r > l) {
                s = s.substring(l, r + 1);
            }
            // 2. 截不出来就交给解析器，它自己会失败
            return mapper.readTree(s);
        } catch (Exception e) {
            // 3. 解析失败返回空对象，调用方按"没有事实"处理，不往外抛
            return mapper.createObjectNode();
        }
    }

    private static FactType parseType(String code) {
        try {
            return FactType.valueOf(code.trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
