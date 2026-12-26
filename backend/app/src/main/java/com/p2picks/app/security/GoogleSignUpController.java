package com.p2picks.app.security;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.databind.JsonNode;
import com.p2picks.app.common.Counters;
import com.p2picks.app.common.JsonBodies;
import com.p2picks.app.common.Refusal;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * After Google sends the browser back, the app's {@code /welcome} page asks what's pending ({@link GoogleCookies}): a
 * returning account to sign in, a new account to name, or why sign-in failed. Either way the session is issued on the
 * app's own request, which carries the browser's earlier session cookie, so that session ends.
 */
@RestController
class GoogleSignUpController {
    static final String EXPIRED = "Your Google sign-in timed out. Continue with Google again.";

    /** A returning account to sign in, a new account's details for the form, or why sign-in failed. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record PendingView(String kind, String email, String suggestedUsername, Boolean admin, String message) {}

    record Requested(String message) {}

    /** {@code linkToken}: the share link they opened first, if any, so waiting for the admin doesn't use up its days. */
    record SignUpBody(@JsonProperty(required = true) String username, @JsonProperty(required = true) Boolean agreed,
            String linkToken) {
        /** The token, or null for none or anything that isn't one: a bad link never stops a sign-up. */
        UUID link() {
            try {
                return linkToken == null ? null : UUID.fromString(linkToken);
            } catch (IllegalArgumentException notAToken) {
                return null;
            }
        }
    }

    private final GoogleSettings settings;
    private final GoogleCookies cookies;
    private final GoogleAccounts accounts;
    private final SessionCookies sessionCookies;
    private final CsrfTokenRepository csrfTokens;
    private final Counters counters;

    GoogleSignUpController(GoogleSettings settings, GoogleCookies cookies, GoogleAccounts accounts,
            SessionCookies sessionCookies, CsrfTokenRepository csrfTokens, Counters counters) {
        this.counters = counters;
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
            case GoogleCookies.Pending.SignIn signIn -> ResponseEntity.ok(new PendingView("signIn", null, null, null,
                    null));
            case GoogleCookies.Pending.SignUp signUp -> ResponseEntity.ok(new PendingView("signUp", signUp.email(),
                    accounts.suggestion(signUp.email()), signUp.admin(), null));
            case GoogleCookies.Pending.Failed failed -> ResponseEntity.ok()
                    .header(HttpHeaders.SET_COOKIE, cookies.clearPending())
                    .body(new PendingView("failed", null, null, null, failed.message()));
        };
    }

    /** Signs in the returning account Google vouched for, ending the browser's earlier session. */
    @PostMapping("/auth/google/sign-in")
    ResponseEntity<Void> signIn(HttpServletRequest request, HttpServletResponse response) {
        if (!settings.enabled()) throw Refusal.notFound("Google sign-in isn't available here.");
        if (!(cookies.pending(request).orElse(null) instanceof GoogleCookies.Pending.SignIn pending)) {
            throw new Refusal(410, "sign_in_expired", EXPIRED);
        }
        // Once only: a copied cookie can't mint more sessions, even after the account signs out. Kept for the
        // cookie's whole life (counters are shared by every instance).
        if (pending.id() == null || counters.hit("google-sign-in:" + pending.id(), Duration.ofMinutes(10)).count() > 1) {
            throw new Refusal(410, "sign_in_expired", EXPIRED);
        }
        Sessions.Issued session = accounts.finishSignIn(pending, sessionCookies.sessionToken(request));
        response.addHeader(HttpHeaders.SET_COOKIE, sessionCookies.session(session.token(), session.maxAge()));
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearPending());
        csrfTokens.saveToken(null, request, response);
        return ResponseEntity.noContent().build();
    }

    /**
     * After the 18+ and terms confirmation: an admin's account is created and signed in (204); anyone else's username
     * goes to the admin as a sign-up request (202, with what to do next).
     */
    @PostMapping("/auth/google/sign-up")
    ResponseEntity<?> signUp(@RequestBody JsonNode input, HttpServletRequest request,
            HttpServletResponse response) {
        if (!settings.enabled()) throw Refusal.notFound("Google sign-in isn't available here.");
        var body = JsonBodies.read(input, SignUpBody.class);
        if (!(cookies.pending(request).orElse(null) instanceof GoogleCookies.Pending.SignUp pending)) {
            throw new Refusal(410, "sign_up_expired", EXPIRED);
        }
        var issued = accounts.signUp(pending, body.username(), Boolean.TRUE.equals(body.agreed()), body.link(),
                sessionCookies.sessionToken(request));
        if (issued.isEmpty()) {
            // A request for the admin to approve (SignupRequests): nothing is signed in.
            return ResponseEntity.accepted().header(HttpHeaders.SET_COOKIE, cookies.clearPending())
                    .body(new Requested(SignupRequests.REQUESTED));
        }
        Sessions.Issued session = issued.get();
        response.addHeader(HttpHeaders.SET_COOKIE, sessionCookies.session(session.token(), session.maxAge()));
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearPending());
        csrfTokens.saveToken(null, request, response);
        return ResponseEntity.noContent().build();
    }
}
