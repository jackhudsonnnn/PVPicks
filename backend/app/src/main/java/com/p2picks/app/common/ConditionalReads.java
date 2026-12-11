package com.p2picks.app.common;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Base64;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.ShallowEtagHeaderFilter;

/**
 * Conditional reads for the app's own revalidation (docs/site/adr/0007-home-feed-reads.md). Every successful JSON
 * {@code GET} carries an {@code ETag}: a SHA-256 of the body. A request whose {@code If-None-Match} names it gets
 * {@code 304} with no body, so a refetch after a realtime nudge that changed nothing for this viewer costs no
 * transfer, parsing or rendering.
 *
 * <p>Responses keep {@code Cache-Control: no-store}: the browser never stores private data. The client keeps the
 * last body in memory and sends {@code If-None-Match} itself ({@code client/src/lib/api-client.ts}). Spring's filter
 * skips no-store responses because it expects the browser cache to revalidate, hence the override.
 *
 * <p>The tag is the body's own hash, so a 304 can only mean "identical bytes": it can't be stale, and it can't
 * reveal anything to a caller who doesn't already hold the same body. Runs inside the security chain (default
 * filter order), so refused and signed-out requests never reach it.
 */
@Component
class ConditionalReads extends ShallowEtagHeaderFilter {

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        // Only GETs are buffered; the WebSocket handshake and the docs site stream their own way.
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !HttpMethod.GET.matches(request.getMethod()) || path.equals("/ws") || path.startsWith("/ws/")
                || path.equals("/docs") || path.startsWith("/docs/");
    }

    @Override
    protected boolean isEligibleForEtag(HttpServletRequest request, HttpServletResponse response, int status,
                                        InputStream body) {
        String type = response.getContentType();
        boolean eligible = !response.isCommitted() && status == HttpServletResponse.SC_OK && type != null
                && type.startsWith("application/json");
        // Spring Security's no-cache headers skip a 304, so a revalidated read would go out without them: mark the
        // read no-store here (before either is written), unless it chose its own caching.
        if (eligible && response.getHeader(HttpHeaders.CACHE_CONTROL) == null) {
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        }
        return eligible;
    }

    @Override
    protected String generateETagHeaderValue(InputStream body, boolean weak) throws IOException {
        MessageDigest sha256;
        try {
            sha256 = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
        byte[] buffer = new byte[8192];
        for (int read = body.read(buffer); read != -1; read = body.read(buffer)) sha256.update(buffer, 0, read);
        // 128 bits is plenty to tell two bodies apart.
        return "\"" + Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOf(sha256.digest(), 16))
                + "\"";
    }
}
