package com.health.agent.platform.identity;

import com.health.agent.kernel.domain.Session;
import com.health.agent.platform.api.ApiErrors;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 请求头怎么变成"这次是谁"。
 *
 * <p>三种情况必须分清：没带令牌是匿名、带了坏的令牌是 401、带了好的令牌是那个账号。
 * 把"坏令牌"混进"匿名"，等于让被踢掉的设备换个身份接着用。
 */
class RequestIdentityTest {

    private final InMemoryIdentityPort identities = new InMemoryIdentityPort(Map.of("tok-alice", "acc-alice"));
    private final RequestIdentity identity = new RequestIdentity(identities);

    @Test
    void noHeaderMeansAnonymous() {
        RequestIdentity.Caller who = identity.caller(null);

        assertThat(who.userId()).isEqualTo(RequestIdentity.ANONYMOUS);
        assertThat(who.tenantId()).isEqualTo(Session.DEFAULT_TENANT);
    }

    @Test
    void aMalformedHeaderIsTreatedAsAnonymous() {
        // 不是 Bearer 的头不当成令牌：老前端可能还在发别的东西
        assertThat(identity.caller("Basic abc").userId()).isEqualTo(RequestIdentity.ANONYMOUS);
        assertThat(identity.caller("Bearer   ").userId()).isEqualTo(RequestIdentity.ANONYMOUS);
    }

    @Test
    void aGoodTokenIsTheAccount() {
        assertThat(identity.caller("Bearer tok-alice").userId()).isEqualTo("acc-alice");
        // 大小写不该影响结果：RFC 里 scheme 是大小写不敏感的
        assertThat(identity.caller("bearer tok-alice").userId()).isEqualTo("acc-alice");
    }

    @Test
    void aBadTokenIsUnauthorizedNotAnonymous() {
        assertThatThrownBy(() -> identity.caller("Bearer not-a-real-token"))
                .isInstanceOf(ApiErrors.Unauthorized.class);
    }

    @Test
    void theTenantComesFromTheAccountNotFromTheClient() {
        // 客户端没有地方能指定租户了：两个不同账号拿到的租户段都是默认值
        assertThat(identity.caller("Bearer tok-alice").tenantId()).isEqualTo(Session.DEFAULT_TENANT);
        identities.issue("tok-bob", "acc-bob");
        assertThat(identity.caller("Bearer tok-bob").tenantId()).isEqualTo(Session.DEFAULT_TENANT);
    }

    @Test
    void aRevokedTokenStopsWorkingImmediately() {
        assertThat(identity.caller("Bearer tok-alice").userId()).isEqualTo("acc-alice");

        identities.revoke("tok-alice");

        assertThatThrownBy(() -> identity.caller("Bearer tok-alice"))
                .isInstanceOf(ApiErrors.Unauthorized.class);
    }
}
