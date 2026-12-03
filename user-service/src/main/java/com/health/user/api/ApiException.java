package com.health.user.api;

import org.springframework.http.HttpStatus;

/**
 * 接口层的业务异常：带机器可读的 code 与 retryable，由 ApiExceptionHandler 落成统一错误体。
 */
public class ApiException extends RuntimeException {

    private final HttpStatus status;
    private final String code;
    private final boolean retryable;

    private ApiException(HttpStatus status, String code, String message, boolean retryable) {
        super(message);
        this.status = status;
        this.code = code;
        this.retryable = retryable;
    }

    public static ApiException badRequest(String message) {
        return new ApiException(HttpStatus.BAD_REQUEST, "10002", message, false);
    }

    public static ApiException unauthorized(String message) {
        return new ApiException(HttpStatus.UNAUTHORIZED, "10003", message, false);
    }

    /** 锁住：等一会儿再来，所以 retryable。 */
    public static ApiException locked(String message) {
        return new ApiException(HttpStatus.LOCKED, "10004", message, true);
    }

    /** 发得太频：与锁定同理，等一会儿再来。 */
    public static ApiException tooManyRequests(String message) {
        return new ApiException(HttpStatus.TOO_MANY_REQUESTS, "10005", message, true);
    }

    public static ApiException notFound(String message) {
        return new ApiException(HttpStatus.NOT_FOUND, "10001", message, false);
    }

    public HttpStatus status() {
        return status;
    }

    public String code() {
        return code;
    }

    public boolean retryable() {
        return retryable;
    }
}
