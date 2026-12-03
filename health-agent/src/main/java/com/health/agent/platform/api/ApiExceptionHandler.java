package com.health.agent.platform.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 把接口层的两类异常映射成对应的 HTTP 状态码。
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(ApiErrors.NotFound.class)
    public ResponseEntity<Map<String, Object>> notFound(ApiErrors.NotFound e) {
        return body(HttpStatus.NOT_FOUND, "10001", e.getMessage(), false);
    }

    @ExceptionHandler(ApiErrors.BadRequest.class)
    public ResponseEntity<Map<String, Object>> badRequest(ApiErrors.BadRequest e) {
        return body(HttpStatus.BAD_REQUEST, "10002", e.getMessage(), false);
    }

    @ExceptionHandler(ApiErrors.Unauthorized.class)
    public ResponseEntity<Map<String, Object>> unauthorized(ApiErrors.Unauthorized e) {
        return body(HttpStatus.UNAUTHORIZED, "10003", e.getMessage(), false);
    }

    @ExceptionHandler(ApiErrors.Unavailable.class)
    public ResponseEntity<Map<String, Object>> unavailable(ApiErrors.Unavailable e) {
        // 可重试：认证服务缓过来之后同一个请求就对了
        return body(HttpStatus.SERVICE_UNAVAILABLE, "10006", e.getMessage(), true);
    }

    private static ResponseEntity<Map<String, Object>> body(
            HttpStatus status, String code, String message, boolean retryable) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", code);
        out.put("message", message == null ? "" : message);
        out.put("retryable", retryable);
        return ResponseEntity.status(status).body(out);
    }
}
