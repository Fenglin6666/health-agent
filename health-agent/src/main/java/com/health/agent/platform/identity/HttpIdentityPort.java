package com.health.agent.platform.identity;

import com.health.agent.platform.api.ApiErrors;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.Map;
import java.util.Optional;

/**
 * 走 user-service 的 {@code /internal/auth/introspect} 认人。
 *
 * <p>不缓存： revocation 要立刻生效，缓存一秒就意味着被踢掉的设备还能多看一秒别人的数据。
 */
public class HttpIdentityPort implements IdentityPort {

    private static final Duration TIMEOUT = Duration.ofSeconds(2);

    private final RestClient http;

    public HttpIdentityPort(String baseUrl) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(TIMEOUT);
        factory.setReadTimeout(TIMEOUT);
        this.http = RestClient.builder().baseUrl(baseUrl).requestFactory(factory).build();
    }

    @Override
    public Optional<String> accountId(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            IntrospectResponse who = http.post()
                    .uri("/internal/auth/introspect")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("token", token))
                    .retrieve()
                    .body(IntrospectResponse.class);
            return Optional.ofNullable(who).map(IntrospectResponse::accountId);
        } catch (HttpClientErrorException.Unauthorized e) {
            // 401 是"这枚令牌不成立"，不是故障：过期的、被挤掉的、退出登录的都走这里
            return Optional.empty();
        } catch (RestClientException e) {
            // 连不上与 5xx 一律当故障：降级成匿名会把该归到账号的会话落到无主处
            throw new ApiErrors.Unavailable("认证服务暂时不可用");
        }
    }

    /** 只取 accountId；另外两个字段是给别的下游用的，这里用不上就不声明。 */
    record IntrospectResponse(String accountId) {
    }
}
