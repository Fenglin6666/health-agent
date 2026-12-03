package com.health.agent.platform.api;

/**
 * 接口层的错误：404 不存在、400 参数非法、401 身份不被承认、503 认证服务连不上。
 */
public final class ApiErrors {

    private ApiErrors() {}

    /** 404：资源不存在，或存在但不属于当前租户。 */
    public static class NotFound extends RuntimeException {
        public NotFound(String message) {
            super(message);
        }
    }

    /** 400：参数非法（如租户 ID 格式不对）。 */
    public static class BadRequest extends RuntimeException {
        public BadRequest(String message) {
            super(message);
        }
    }

    /** 401：带了令牌，但这枚令牌不被承认。没带令牌是匿名，走的是另一条路，不该抛这个。 */
    public static class Unauthorized extends RuntimeException {
        public Unauthorized(String message) {
            super(message);
        }
    }

    /** 503：认证服务连不上。不能降级成匿名——那会把一个"该归到账号"的会话落到无主处。 */
    public static class Unavailable extends RuntimeException {
        public Unavailable(String message) {
            super(message);
        }
    }
}
