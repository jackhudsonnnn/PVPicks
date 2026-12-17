package com.p2picks.app.common;

import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Answers a {@link Refusal} thrown anywhere in a request with its own status, code and message. */
@RestControllerAdvice
class ApiErrorHandlers {
    @ExceptionHandler(Refusal.class)
    ResponseEntity<Map<String, String>> refused(Refusal refusal) {
        ResponseEntity<Map<String, String>> error = ApiErrors.error(refusal.status(), refusal.code(), refusal.getMessage());
        if (refusal.retryAfterSeconds() == 0) return error;
        return ResponseEntity.status(error.getStatusCode()).headers(error.getHeaders())
                .header("Retry-After", Long.toString(refusal.retryAfterSeconds())).body(error.getBody());
    }
}
