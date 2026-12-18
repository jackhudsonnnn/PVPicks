package com.p2picks.app.security;

import java.time.Duration;
import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

/**
 * The app's cookie names and the session cookie's attributes in one place, for endpoints outside this module that end a
 * session. Cookies are {@code Secure} in every mode but dev, which uses plain HTTP: it follows the mode, like the
 * origin check, so a production profile can't forget it. Secure cookies also get the {@code __Host-} prefix, so the browser only accepts them from this exact
 * host (Secure, {@code Path=/}, no Domain): a sibling subdomain can't plant one to sign a visitor in as someone else.
 */
@Component
public class SessionCookies {
    private final boolean secure;

    @org.springframework.beans.factory.annotation.Autowired
    SessionCookies(com.p2picks.app.common.AppMode mode) {
        this(mode != com.p2picks.app.common.AppMode.DEV);
    }

    SessionCookies(boolean secure) {
        this.secure = secure;
    }

    /** A cookie's name here: {@code __Host-<base>} when cookies are Secure, else {@code <base>}. */
    String name(String base) {
        return secure ? "__Host-" + base : base;
    }

    /** The browser's session cookie, if it sent one. */
    String sessionToken(jakarta.servlet.http.HttpServletRequest request) {
        jakarta.servlet.http.Cookie[] all = request.getCookies();
        if (all == null) return null;
        String name = name("session");
        return java.util.Arrays.stream(all).filter(cookie -> cookie.getName().equals(name))
                .map(jakarta.servlet.http.Cookie::getValue).findFirst().orElse(null);
    }

    /** Every session cookie the browser sent (more than one is refused as ambiguous). */
    java.util.List<String> sessionTokens(jakarta.servlet.http.HttpServletRequest request) {
        jakarta.servlet.http.Cookie[] all = request.getCookies();
        if (all == null) return java.util.List.of();
        String name = name("session");
        return java.util.Arrays.stream(all).filter(cookie -> cookie.getName().equals(name))
                .map(jakarta.servlet.http.Cookie::getValue).toList();
    }

    String session(String value, Duration maxAge) {
        return ResponseCookie.from(name("session"), value).httpOnly(true).secure(secure)
                .sameSite("Strict").path("/").maxAge(maxAge).build().toString();
    }

    /** A Set-Cookie value that clears the session cookie. */
    public String cleared() {
        return session("", Duration.ZERO);
    }

    boolean secure() {
        return secure;
    }
}
