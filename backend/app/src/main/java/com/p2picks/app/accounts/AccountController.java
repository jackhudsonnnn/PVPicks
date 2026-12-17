package com.p2picks.app.accounts;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.p2picks.app.common.JsonBodies;

import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.security.SessionCookies;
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
        deletion.delete(jwt, JsonBodies.read(input, DeleteBody.class).username());
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, cookies.cleared()).build();
    }

    /** The account's username, typed to confirm. */
    record DeleteBody(@JsonProperty(required = true) String username) {}
}
