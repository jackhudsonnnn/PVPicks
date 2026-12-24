package com.p2picks.app.security;

import com.p2picks.app.common.ApiErrors;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** The admin's sign-up requests (Users, Sign-up requests). `/admin/**` is admin-only (SessionSecurity). */
@RestController
class SignupRequestController {
    private final SignupRequests requests;

    SignupRequestController(SignupRequests requests) {
        this.requests = requests;
    }

    @GetMapping("/admin/signup-requests")
    ResponseEntity<?> list(@AuthenticationPrincipal Jwt jwt, @RequestParam(required = false) String cursor) {
        try {
            SignupRequests.Page page = requests.list(jwt, cursor);
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("items", page.items());
            body.put("nextCursor", page.nextCursor());
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException invalid) {
            return ApiErrors.badCursor();
        }
    }

    /** Creates the account the request asked for. */
    @PostMapping("/admin/signup-requests/{requestId}/approve")
    ResponseEntity<?> approve(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID requestId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(requests.approve(jwt, requestId));
    }

    /** Declines (deletes) the request; one that's gone already is fine. */
    @DeleteMapping("/admin/signup-requests/{requestId}")
    ResponseEntity<?> decline(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID requestId) {
        requests.decline(jwt, requestId);
        return ResponseEntity.noContent().build();
    }
}
