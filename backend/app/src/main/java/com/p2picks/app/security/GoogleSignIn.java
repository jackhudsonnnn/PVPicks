package com.p2picks.app.security;

import com.p2picks.app.common.ApiErrors;
import com.p2picks.app.common.RateLimiter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.AuthorizationRequestRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestCustomizers;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.ClientAuthenticationMethod;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.oidc.IdTokenClaimNames;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.csrf.CsrfTokenRepository;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

/**
 * Signing in with Google (ADR 0008): the OAuth 2 authorization code flow with PKCE and an OpenID Connect ID token,
 * through Spring Security's client. The app links to {@code /api/auth/oauth2/google}, which sends the browser to
 * Google; Google sends it back to {@code /api/auth/oauth2/callback/google}, where Spring checks the state, swaps the code
 * for an ID token and checks its signature, issuer, audience, expiry and nonce. Then:
 * <ul>
 *   <li>a linked, active account gets a session and goes to the app ({@link GoogleAccounts});</li>
 *   <li>a new person goes to {@code /welcome} to pick a username and confirm the terms
 *   ({@link GoogleSignUpController});</li>
 *   <li>anything else (cancelled at Google, frozen, no longer an admin) goes to {@code /welcome} with the reason.</li>
 * </ul>
 * Nothing is kept on the server between the two legs: the request in progress travels in a signed cookie
 * ({@link GoogleCookies}), and Google's access token is dropped (only the ID token's claims are used).
 */
@Component
class GoogleSignIn {
    static final String START = "/auth/oauth2";
    static final String CALLBACK = "/auth/oauth2/callback/*";
    static final String DIDNT_FINISH = "Google sign-in didn't finish. Try again.";
    /** Starts and returns per address: far above a person retrying, low enough that a script can't use us to hammer Google. */
    static final int ATTEMPTS_PER_MINUTE = 60;

    private final GoogleSettings settings;
    private final GoogleCookies cookies;
    private final GoogleAccounts accounts;
    private final SessionCookies sessionCookies;
    private final CsrfTokenRepository csrfTokens;
    private final RateLimiter limiter;

    GoogleSignIn(GoogleSettings settings, GoogleCookies cookies, GoogleAccounts accounts, SessionCookies sessionCookies,
            CsrfTokenRepository csrfTokens, RateLimiter limiter) {
        this.settings = settings;
        this.cookies = cookies;
        this.accounts = accounts;
        this.sessionCookies = sessionCookies;
        this.csrfTokens = csrfTokens;
        this.limiter = limiter;
    }

    /** Adds the Google flow to the security chain, when Google sign-in is on. */
    void configure(HttpSecurity http) throws Exception {
        if (!settings.enabled()) return;
        var registrations = new InMemoryClientRegistrationRepository(registration());
        var resolver = new DefaultOAuth2AuthorizationRequestResolver(registrations, START);
        resolver.setAuthorizationRequestCustomizer(OAuth2AuthorizationRequestCustomizers.withPkce());
        http.oauth2Login(login -> login
                .clientRegistrationRepository(registrations)
                .authorizedClientRepository(new Discarded())
                // No generated login page: the app has its own.
                .loginPage("/")
                .authorizationEndpoint(endpoint -> endpoint.authorizationRequestResolver(resolver)
                        .authorizationRequestRepository(new CookieRequests()))
                .redirectionEndpoint(endpoint -> endpoint.baseUri(CALLBACK))
                .successHandler(this::succeeded)
                // Only a return that matches this browser's own sign-in may replace a sign-up in progress; a forged
                // link to the return address can't wipe it.
                .failureHandler((request, response, failure) -> fail(request, response, DIDNT_FINISH,
                        cookies.request(request).isPresent())))
                .addFilterBefore(new Throttle(), OAuth2AuthorizationRequestRedirectFilter.class);
    }

    private ClientRegistration registration() {
        return ClientRegistration.withRegistrationId("google")
                .clientId(settings.clientId())
                .clientSecret(settings.clientSecret())
                .clientAuthenticationMethod(ClientAuthenticationMethod.CLIENT_SECRET_BASIC)
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri(settings.redirectUri())
                // The email scope puts email and email_verified in the ID token. With no user-info address, only the
                // ID token's claims are used: there's no second call to Google.
                .scope("openid", "email")
                .authorizationUri(settings.authorizationUri())
                .tokenUri(settings.tokenUri())
                .jwkSetUri(settings.jwkSetUri())
                .issuerUri(settings.issuer())
                .userNameAttributeName(IdTokenClaimNames.SUB)
                .clientName("Google")
                .build();
    }

    private void succeeded(HttpServletRequest request, HttpServletResponse response, Authentication authentication)
            throws IOException {
        OidcUser user = (OidcUser) authentication.getPrincipal();
        var outcome = accounts.signIn(user.getSubject(), user.getEmail(), Boolean.TRUE.equals(user.getEmailVerified()),
                sessionCookies.sessionToken(request));
        switch (outcome) {
            case GoogleAccounts.Outcome.SignedIn signedIn -> {
                response.addHeader(HttpHeaders.SET_COOKIE,
                        sessionCookies.session(signedIn.session().token(), signedIn.session().maxAge()));
                response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearPending());
                csrfTokens.saveToken(null, request, response);
                response.sendRedirect(settings.app("/"));
            }
            case GoogleAccounts.Outcome.SignUp signUp -> {
                response.addHeader(HttpHeaders.SET_COOKIE, cookies.pending(signUp.pending()));
                response.sendRedirect(settings.app("/welcome"));
            }
            case GoogleAccounts.Outcome.Failed failed -> fail(request, response, failed.message(), true);
        }
    }

    /**
     * Sends the browser to {@code /welcome} with the reason. A failure that isn't this browser's own sign-in (no matching
     * request cookie, or throttled) leaves a sign-up in progress alone.
     */
    private void fail(HttpServletRequest request, HttpServletResponse response, String message, boolean own)
            throws IOException {
        response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearRequest());
        boolean signingUp = cookies.pending(request).orElse(null) instanceof GoogleCookies.Pending.SignUp;
        if (own || !signingUp) {
            response.addHeader(HttpHeaders.SET_COOKIE, cookies.pending(new GoogleCookies.Pending.Failed(message)));
        }
        response.sendRedirect(settings.app("/welcome"));
    }

    /** The request in progress lives in a signed cookie, so either leg can land on any backend instance. */
    private final class CookieRequests implements AuthorizationRequestRepository<OAuth2AuthorizationRequest> {
        @Override
        public OAuth2AuthorizationRequest loadAuthorizationRequest(HttpServletRequest request) {
            String state = request.getParameter("state");
            if (state == null) return null;
            return cookies.request(request).filter(saved -> state.equals(saved.getState())).orElse(null);
        }

        @Override
        public void saveAuthorizationRequest(OAuth2AuthorizationRequest authorizationRequest,
                HttpServletRequest request, HttpServletResponse response) {
            response.addHeader(HttpHeaders.SET_COOKIE, authorizationRequest == null ? cookies.clearRequest()
                    : cookies.request(authorizationRequest));
        }

        @Override
        public OAuth2AuthorizationRequest removeAuthorizationRequest(HttpServletRequest request,
                HttpServletResponse response) {
            OAuth2AuthorizationRequest saved = loadAuthorizationRequest(request);
            if (saved != null) response.addHeader(HttpHeaders.SET_COOKIE, cookies.clearRequest());
            return saved;
        }
    }

    /** Google's access token isn't needed after sign-in, so it isn't kept. */
    private static final class Discarded implements OAuth2AuthorizedClientRepository {
        @Override
        public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(String registrationId,
                Authentication principal, HttpServletRequest request) {
            return null;
        }

        @Override
        public void saveAuthorizedClient(OAuth2AuthorizedClient client, Authentication principal,
                HttpServletRequest request, HttpServletResponse response) {}

        @Override
        public void removeAuthorizedClient(String registrationId, Authentication principal, HttpServletRequest request,
                HttpServletResponse response) {}
    }

    /**
     * Limits starts and returns per address. These run in the security filters, before the app's rate limits
     * ({@code common.RateLimits}) could see them, and each return makes a call to Google.
     */
    private final class Throttle extends OncePerRequestFilter {
        @Override
        protected boolean shouldNotFilter(HttpServletRequest request) {
            return !UrlPathHelper.defaultInstance.getPathWithinApplication(request).startsWith(START + "/");
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            var decision = limiter.acquire("auth.google", "address:" + request.getRemoteAddr(), ATTEMPTS_PER_MINUTE,
                    Duration.ofMinutes(1));
            if (decision.allowed()) {
                chain.doFilter(request, response);
                return;
            }
            response.setHeader("Retry-After", Long.toString(decision.retryAfterSeconds()));
            fail(request, response, "Too many sign-in attempts. Try again "
                    + ApiErrors.in(Math.max(1, decision.retryAfterSeconds())) + ".", false);
        }
    }
}
