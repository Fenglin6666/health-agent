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
 * <p>只有一条路：令牌换账号。没有令牌、头格式不对、令牌不被承认，一律 401——
 * 这个应用不提供匿名使用（ADR-0014），放行无令牌请求等于给登录墙留后门。
 */
class RequestIdentityTest {

    private final InMemoryIdentityPort identities = new InMemoryIdentityPort(Map.of("tok-alice", "acc-alice"));
    private final RequestIdentity identity = new RequestIdentity(identities);

    @Test
    void noHeaderIsUnauthorized() {
        assertThatThrownBy(() -> identity.caller(null)).isInstanceOf(ApiErrors.Unauthorized.class);
    }

    @Test
    void aMalformedHeaderIsUnauthorizedToo() {
        // 不是 Bearer 的头不当成令牌，但也不能因此放行
        assertThatThrownBy(() -> identity.caller("Basic abc"))
                .isInstanceOf(ApiErrors.Unauthorized.class);
        assertThatThrownBy(() -> identity.caller("Bearer   "))
                .isInstanceOf(ApiErrors.Unauthorized.class);
    }

    @Test
    void aGoodTokenIsTheAccount() {
        assertThat(identity.caller("Bearer tok-alice").userId()).isEqualTo("acc-alice");
        // 大小写不该影响结果：RFC 里 scheme 是大小写不敏感的
        assertThat(identity.caller("bearer tok-alice").userId()).isEqualTo("acc-alice");
    }

    @Test
    void aBadTokenIsUnauthorized() {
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
