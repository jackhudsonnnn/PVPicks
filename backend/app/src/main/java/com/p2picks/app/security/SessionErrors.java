package com.p2picks.app.security;

import com.p2picks.app.common.ApiErrors;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** A write whose session or token expired before it could commit: rolled back, answered as a signed-out 401. */
@RestControllerAdvice
class SessionErrors {
    @ExceptionHandler(MutationAuthentication.ExpiredSession.class)
    ResponseEntity<Map<String, String>> expired() {
        return ApiErrors.unauthorized();
    }
}
