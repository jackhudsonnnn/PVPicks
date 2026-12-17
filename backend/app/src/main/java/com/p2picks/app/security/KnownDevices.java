package com.p2picks.app.security;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * "Known device" cookies (OWASP's device cookies against lockout attacks): after a right password or code, the browser
 * gets a signed cookie naming the account and a random device id. Sign-in attempts carrying a valid one for the same
 * account count on that device's own budget ({@link LoginThrottle}), so strangers' wrong guesses, which lock the
 * account name for everyone else, can't lock out a device that has signed in before. The cookie is no credential: it
 * only changes which counter an attempt spends, and a stolen one buys a guesser nothing beyond its own small budget.
 *
 * <p>Format: {@code v1.<account>.<device>.<expires epoch s>.<credential>.<HMAC-SHA256>}, keyed from the session
 * secret. {@code credential} fingerprints the account's current way in (a player's code rotation, an admin's password
 * hash), so rotating a code or changing a password voids every device cookie issued before it.
 */
@Component
class KnownDevices {
    static final String COOKIE = "known_device";
    static final Duration LIFETIME = Duration.ofDays(90);
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String CREDENTIAL = """
            SELECT coalesce(c.rotated_at::text, '') || '|' || coalesce(u.password_hash, '')
            FROM users u LEFT JOIN sign_in_codes c ON c.user_id = u.id WHERE u.id = ?
            """;

    private final SecretKeySpec key;
    private final boolean secure;
    private final Clock clock;
    private final Function<UUID, String> credentials;

    @Autowired
    KnownDevices(@Value("${PVPICKS_SESSION_SECRET}") String secret, SessionCookies cookies, JdbcTemplate jdbc) {
        this(secret, cookies.secure(), Clock.systemUTC(),
                account -> jdbc.query(CREDENTIAL, rs -> rs.next() ? rs.getString(1) : "", account));
    }

    KnownDevices(String secret, boolean secure, Clock clock, Function<UUID, String> credentials) {
        this.key = new SecretKeySpec(hmac(Base64.getDecoder().decode(secret), "p2picks known device"), "HmacSHA256");
        this.secure = secure;
        this.clock = clock;
        this.credentials = credentials;
    }

    /** {@code __Host-known_device} when cookies are Secure (see {@link SessionCookies}). */
    private String cookieName() {
        return secure ? "__Host-" + COOKIE : COOKIE;
    }

    /** A Set-Cookie value marking this browser as a known device of the account, for {@link #LIFETIME}. */
    String issue(UUID account) {
        byte[] id = new byte[16];
        RANDOM.nextBytes(id);
        String payload = "v1." + account + "." + HexFormat.of().formatHex(id) + "."
                + clock.instant().plus(LIFETIME).getEpochSecond() + "." + credential(account);
        String value = payload + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(sign(payload));
        return ResponseCookie.from(cookieName(), value).httpOnly(true).secure(secure).sameSite("Strict").path("/")
                .maxAge(LIFETIME).build().toString();
    }

    /**
     * The device id when the request carries a valid, unexpired known-device cookie for this account, issued since its
     * code or password last changed.
     */
    Optional<String> device(HttpServletRequest request, UUID account) {
        if (account == null || request.getCookies() == null) return Optional.empty();
        String name = cookieName();
        return Arrays.stream(request.getCookies()).filter(cookie -> cookie.getName().equals(name))
                .map(Cookie::getValue).map(value -> verify(value, account)).flatMap(Optional::stream).findFirst();
    }

    private Optional<String> verify(String value, UUID account) {
        int last = value.lastIndexOf('.');
        if (last < 0) return Optional.empty();
        String payload = value.substring(0, last);
        byte[] signature;
        try {
            signature = Base64.getUrlDecoder().decode(value.substring(last + 1));
        } catch (IllegalArgumentException notBase64) {
            return Optional.empty();
        }
        if (!MessageDigest.isEqual(sign(payload), signature)) return Optional.empty();
        String[] parts = payload.split("\\.");
        if (parts.length != 5 || !parts[0].equals("v1") || !parts[1].equals(account.toString())) return Optional.empty();
        try {
            if (Long.parseLong(parts[3]) <= clock.instant().getEpochSecond()) return Optional.empty();
        } catch (NumberFormatException malformed) {
            return Optional.empty();
        }
        if (!MessageDigest.isEqual(parts[4].getBytes(StandardCharsets.UTF_8),
                credential(account).getBytes(StandardCharsets.UTF_8))) {
            return Optional.empty();
        }
        return Optional.of(parts[2]);
    }

    /** A short keyed fingerprint of the account's current code or password; changes when either does. */
    private String credential(UUID account) {
        return HexFormat.of().formatHex(sign("credential|" + account + "|" + credentials.apply(account)), 0, 8);
    }

    private byte[] sign(String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static byte[] hmac(byte[] root, String label) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(root, "HmacSHA256"));
            return mac.doFinal(label.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
