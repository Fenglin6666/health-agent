package com.health.user.api;

import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 把业务异常与参数校验失败落成 {@code {"code","message","retryable"}} 三字段错误体。
 */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<Map<String, Object>> api(ApiException e) {
        return body(e.status().value(), e.code(), e.getMessage(), e.retryable());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> invalid(MethodArgumentNotValidException e) {
        String message = e.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(err -> err.getDefaultMessage() == null ? "请求参数不合法" : err.getDefaultMessage())
                .orElse("请求参数不合法");
        return body(400, "10002", message, false);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> unreadable(HttpMessageNotReadableException e) {
        return body(400, "10002", "请求体不是合法 JSON", false);
    }

    private static ResponseEntity<Map<String, Object>> body(
            int status, String code, String message, boolean retryable) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("code", code);
        out.put("message", message == null ? "" : message);
        out.put("retryable", retryable);
        return ResponseEntity.status(status).body(out);
    }
}
