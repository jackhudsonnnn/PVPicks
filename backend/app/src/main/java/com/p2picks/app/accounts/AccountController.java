package com.p2picks.app.accounts;

import static com.p2picks.app.common.ApiErrors.error;

import com.p2picks.app.common.WriteOutcome;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.security.SessionCookies;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AccountController {
    private final AccountDeletionService deletion;
    private final SessionCookies cookies;
    AccountController(AccountDeletionService deletion, SessionCookies cookies) {
        this.cookies = cookies;
        this.deletion = deletion;
    }

    /**
     * Deletes the caller's account once they've typed their username to confirm. Not idempotency-keyed: once it
     * succeeds the session is gone, so a retry can only fail authentication.
     */
    @PostMapping("/me/delete")
    ResponseEntity<?> delete(@AuthenticationPrincipal Jwt jwt, @RequestBody JsonNode input) {
        if (!input.isObject() || input.size() != 1 || !input.path("username").isTextual()) {
            return error(400, "bad_request", "Type your username to confirm.");
        }
        WriteOutcome outcome = deletion.delete(jwt, input.path("username").textValue());
        if (!outcome.succeeded()) return outcome.error("Your account isn't here anymore.");
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookies.cleared())
                .cacheControl(CacheControl.noStore()).build();
    }
}
