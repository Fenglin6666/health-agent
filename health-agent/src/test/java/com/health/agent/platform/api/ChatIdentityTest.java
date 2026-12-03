package com.health.agent.platform.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.health.agent.execute.AgentRuntime;
import com.health.agent.kernel.domain.Session;
import com.health.agent.memory.DigestBuilder;
import com.health.agent.memory.Librarian;
import com.health.agent.platform.SessionStore;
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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * 主服务认人：有令牌认账号，没令牌一律 401——这个应用没有匿名使用（ADR-0014）。
 *
 * <p>直接 new 控制器（和仓库里其它接口测试一个路子），不启 user-service——这是"不启它也能跑全部单测"的落点。
 */
class ChatIdentityTest {

    private SessionStore sessions;
    private InMemoryIdentityPort identities;
    private ChatController controller;

    @BeforeEach
    void setUp() {
        sessions = new SessionStore(new InMemorySessionRepository());
        identities = new InMemoryIdentityPort(Map.of("tok-alice", "acc-alice", "tok-bob", "acc-bob"));
        controller = new ChatController(sessions,
                mock(RedFlagScanner.class),
                mock(OffTopicFilter.class),
                mock(RoutingStats.class),
                mock(AgentRuntime.class),
                mock(SafetyGate.class),
                mock(DigestBuilder.class),
                mock(Librarian.class),
                new InMemoryTurnEventStore(),
                new RequestIdentity(identities),
                new ObjectMapper());
    }

    @Test
    void aTokenIsRequiredToStartASession() {
        assertThatThrownBy(() -> controller.createSession(null))
                .isInstanceOf(ApiErrors.Unauthorized.class);
    }

    @Test
    void aSessionCreatedWithATokenBelongsToThatAccount() {
        String id = (String) controller.createSession("Bearer tok-alice").get("session_id");

        // 落库的 user_id 就是账号：所有归属与记忆都挂在这一列上
        assertThat(sessions.find(id).orElseThrow().userId()).isEqualTo("acc-alice");
    }

    @Test
    void aSessionAlwaysHasAnOwner() {
        String id = (String) controller.createSession("Bearer tok-alice").get("session_id");
        Session session = sessions.find(id).orElseThrow();

        assertThat(session.memoryOwner()).isEqualTo("default:acc-alice:self");
    }

    @Test
    void anotherAccountCannotReadMySession() {
        String id = (String) controller.createSession("Bearer tok-alice").get("session_id");

        // 404 而不是 403：状态码差异本身就能证明"这个会话存在"
        assertThatThrownBy(() -> controller.session(id, "Bearer tok-bob"))
                .isInstanceOf(ApiErrors.NotFound.class);
    }

    @Test
    void noTokenCannotReadAnySession() {
        String id = (String) controller.createSession("Bearer tok-alice").get("session_id");

        // 匿名没有位置了：连"查一下有没有这个会话"的机会都不给
        assertThatThrownBy(() -> controller.session(id, null))
                .isInstanceOf(ApiErrors.Unauthorized.class);
    }

    @Test
    void theSessionListOnlyShowsMyOwn() {
        String aliceId = (String) controller.createSession("Bearer tok-alice").get("session_id");
        controller.createSession("Bearer tok-bob");
        // 列表口径是"有消息的会话"，没说话的空会话不算一次对话
        sessions.find(aliceId).orElseThrow().addUser("我这两天头有点疼");

        // 列表以前靠查询参数 userId，改一个字符串就能看别人的；现在只能从令牌里来
        List<?> aliceSees = (List<?>) controller.listSessions(20, "Bearer tok-alice").get("sessions");
        List<?> bobSees = (List<?>) controller.listSessions(20, "Bearer tok-bob").get("sessions");

        assertThat(aliceSees).hasSize(1);
        assertThat(bobSees).isEmpty();
    }

    @Test
    void aBadTokenIsRejectedBeforeAnythingIsCreated() {
        assertThatThrownBy(() -> controller.createSession("Bearer expired-token"))
                .isInstanceOf(ApiErrors.Unauthorized.class);
        // 401 之后不该留下半个会话
        assertThat(sessions.size()).isZero();
    }
}
