package com.health.agent.platform.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.health.agent.execute.AgentRuntime;
import com.health.agent.kernel.api.Decision;
import com.health.agent.kernel.infra.LlmClient;
import com.health.agent.llm.LlmProperties;
import com.health.agent.memory.ContradictionDetector;
import com.health.agent.memory.DigestBuilder;
import com.health.agent.memory.FactLedger;
import com.health.agent.memory.InMemoryContradictionStore;
import com.health.agent.memory.InMemoryFactLedger;
import com.health.agent.memory.InMemoryHabitStore;
import com.health.agent.memory.Librarian;
import com.health.agent.memory.ProfileAggregator;
import com.health.agent.platform.SessionStore;
import com.health.agent.platform.config.PromptLoader;
import com.health.agent.platform.identity.InMemoryIdentityPort;
import com.health.agent.platform.identity.RequestIdentity;
import com.health.agent.platform.persistence.InMemorySessionRepository;
import com.health.agent.platform.persistence.InMemoryTurnEventStore;
import com.health.agent.routing.OffTopicFilter;
import com.health.agent.routing.RoutingStats;
import com.health.agent.safety.RedFlagScanner;
import com.health.agent.safety.SafetyGate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * 记忆按账号隔离：匿名不落，登录才落，落下的只归那一个账号。
 *
 * <p>抽取走一个固定返回的模型桩，别的都是真实现——这样"记不记得住"测的是账本，不是桩。
 */
class MemoryPerAccountTest {

    /** 模型每次都说同一件事，省得为了造事实去调真模型。 */
    private static final String EXTRACTION = """
            {"habits":[],
             "facts":[{"type":"ALLERGY","key":"青霉素","value":"过敏","confidence":0.9,
                       "evidence":"我对青霉素过敏"}]}
            """;

    private static final String SAID = "我对青霉素过敏，昨天吃了阿莫西林，现在身上起疹子了";

    private FactLedger ledger;
    private SessionStore sessions;
    private ChatController chat;
    private MemoryController memory;

    @BeforeEach
    void setUp() {
        ledger = new InMemoryFactLedger();
        var contradictions = new InMemoryContradictionStore();
        var habits = new InMemoryHabitStore();
        var digest = new DigestBuilder(ledger, contradictions, habits);
        var librarian = new Librarian(llmStub(), new PromptLoader(), ledger,
                new ContradictionDetector(), contradictions, habits, new ObjectMapper(),
                new LlmProperties(null, null, "test-model", null, 0, 0, true, null));

        sessions = new SessionStore(new InMemorySessionRepository());
        var identity = new RequestIdentity(
                new InMemoryIdentityPort(Map.of("tok-alice", "acc-alice", "tok-bob", "acc-bob")));

        chat = new ChatController(sessions,
                mock(RedFlagScanner.class),
                mock(OffTopicFilter.class),
                mock(RoutingStats.class),
                mock(AgentRuntime.class),
                mock(SafetyGate.class),
                digest,
                librarian,
                new InMemoryTurnEventStore(),
                identity,
                new ObjectMapper());
        memory = new MemoryController(new ProfileAggregator(ledger),
                contradictions, digest, ledger, habits, identity);
    }

    @Test
    void anAnonymousTurnWritesNoFacts() {
        String id = newSession(null);

        assertThat(chat.consolidate(id, null).get("facts_written")).isEqualTo(0);
        assertThat(ledger.size()).isZero();
    }

    @Test
    void aSignedInTurnWritesFactsUnderThatAccount() {
        String id = newSession("Bearer tok-alice");

        assertThat(chat.consolidate(id, "Bearer tok-alice").get("facts_written")).isEqualTo(1);
        // 归属键 = 租户:账号:self，事实挂在这个键下而不是随便一个键下
        assertThat(ledger.snapshot("default:acc-alice:self")).isNotEmpty();
    }

    @Test
    void anotherAccountReadsAnEmptyProfile() {
        String id = newSession("Bearer tok-alice");
        chat.consolidate(id, "Bearer tok-alice");

        Map<String, Object> bobsProfile = memory.profile("Bearer tok-bob");

        assertThat((List<?>) bobsProfile.get("pages")).isEmpty();
        assertThat(bobsProfile.get("digest")).isEqualTo("");
    }

    @Test
    void anAnonymousCallerReadsAnEmptyProfileToo() {
        String id = newSession("Bearer tok-alice");
        chat.consolidate(id, "Bearer tok-alice");

        // 以前 userId 是查询参数，谁都能读别人的档案；现在只剩令牌，匿名读到的是空的
        assertThat((List<?>) memory.profile(null).get("pages")).isEmpty();
    }

    @Test
    void theSameAccountInAnotherSessionStartsWithItsFacts() {
        String first = newSession("Bearer tok-alice");
        chat.consolidate(first, "Bearer tok-alice");

        Map<String, Object> opened = chat.createSession("Bearer tok-alice");

        // 换会话不换人：上一轮抽到的事实要出现在新会话的画像里
        assertThat(opened.get("session_id")).isNotEqualTo(first);
        assertThat((String) opened.get("profile_digest")).contains("青霉素");
    }

    private String newSession(String auth) {
        String id = (String) chat.createSession(auth).get("session_id");
        sessions.find(id).orElseThrow().addUser(SAID);
        return id;
    }

    private static LlmClient llmStub() {
        return new LlmClient() {
            @Override
            public Decision decide(LlmRequest request) {
                throw new UnsupportedOperationException("抽取不走结构化决策");
            }

            @Override
            public String generate(LlmRequest request) {
                return EXTRACTION;
            }

            @Override
            public void generateStream(LlmRequest request, Consumer<String> onToken) {
                throw new UnsupportedOperationException("抽取不走流式");
            }
        };
    }
}
