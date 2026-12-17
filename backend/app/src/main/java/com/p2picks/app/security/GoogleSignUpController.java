package com.p2picks.app.security;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.JsonBodies;
import com.p2picks.app.common.Refusal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * After Google sends the browser back, the app's {@code /welcome} page asks what's pending ({@link GoogleCookies}): a
 * new account to name, or why sign-in failed. A sign-up then creates the account and signs it in.
 */
@RestController
class GoogleSignUpController {
    static final String EXPIRED = "Your Google sign-in timed out. Continue with Google again.";

    /** A new account's details for the form, or why sign-in failed. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PendingView(String kind, String email, String suggestedUsername, Boolean admin, String message) {}

    record SignUpBody(@JsonProperty(required = true) String username, @JsonProperty(required = true) Boolean agreed) {}

    private final GoogleSettings settings;
    private final GoogleCookies cookies;
    private final GoogleAccounts accounts;
    private final SessionCookies sessionCookies;
    private final CsrfTokenRepository csrfTokens;

    GoogleSignUpController(GoogleSettings settings, GoogleCookies cookies, GoogleAccounts accounts,
            SessionCookies sessionCookies, CsrfTokenRepository csrfTokens) {
        this.settings = settings;
        this.cookies = cookies;
        this.accounts = accounts;
        this.sessionCookies = sessionCookies;
        this.csrfTokens = csrfTokens;
    }

    /** What's pending after Google; 404 when nothing is (or it expired). A failure is shown once. */
    @GetMapping("/auth/google/pending")
    ResponseEntity<PendingView> pending(HttpServletRequest request) {
        if (!settings.enabled()) throw Refusal.notFound("Google sign-in isn't available here.");
        var pending = cookies.pending(request)
                .orElseThrow(() -> Refusal.notFound("Nothing is waiting. Continue with Google to sign in."));
        return switch (pending) {
            case GoogleCookies.Pending.SignUp signUp -> ResponseEntity.ok(new PendingView("signUp", signUp.email(),
                    accounts.suggestion(signUp.email()), signUp.admin(), null));
            case GoogleCookies.Pending.Failed failed -> ResponseEntity.ok()
                    .header(HttpHeaders.SET_COOKIE, cookies.clearPending())
                    .body(new PendingView("failed", null, null, null, failed.message()));
        };
    }

    /** Creates the new account with its username, after the 18+ and terms confirmation, and signs it in. */
    @PostMapping("/auth/google/sign-up")
    ResponseEntity<Void> signUp(@RequestBody JsonNode input, HttpServletRequest request,
            HttpServletResponse response) {
        if (!settings.enabled()) throw Refusal.notFound("Google sign-in isn't available here.");
        var body = JsonBodies.read(input, SignUpBody.class);
        if (!(cookies.pending(request).orElse(null) instanceof GoogleCookies.Pending.SignUp pending)) {
            throw new Refusal(410, "sign_up_expired", EXPIRED);
        }
        Sessions.Issued session = accounts.signUp(pending, body.username(), Boolean.TRUE.equals(body.agreed()),
                sessionCookies.sessionToken(request));
        response.addHeader(HttpHeaders.SET_COOKIE, sessionCookies.session(session.token(), session.maxAge()));
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearPending());
        csrfTokens.saveToken(null, request, response);
        return ResponseEntity.noContent().build();
    }
}
