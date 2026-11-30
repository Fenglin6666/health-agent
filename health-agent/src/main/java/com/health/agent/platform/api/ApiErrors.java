package com.health.agent.platform.api;

/**
 * 接口层的两类错误：404 不存在与 400 参数非法。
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
}
