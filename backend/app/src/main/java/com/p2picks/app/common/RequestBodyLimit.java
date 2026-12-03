package com.p2picks.app.common;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.unit.DataSize;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Refuses request bodies over {@code pvpicks.request-body-limit} before anything reads them, so nobody, signed in or
 * not, can make the server parse megabytes of JSON. The largest real request is a few tens of KB (a 2,000-character
 * chat message, a 500-receipt settle, a 100-sample perf batch). It runs ahead of the security filters and answers
 * 413 {@code payload_too_large}.
 *
 * <p>A declared {@code Content-Length} over the limit is refused without reading the body (the container enforces the
 * declared length). A body without one (chunked, or HTTP/2) is read up to one byte past the limit: refused if it's
 * longer, otherwise handed on from memory. Caddy enforces the same cap at the edge ({@code infra/caddy/Caddyfile}); this
 * covers a deployment without it.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
class RequestBodyLimit extends OncePerRequestFilter {
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS");
    private final int limit;

    RequestBodyLimit(@Value("${pvpicks.request-body-limit:128KB}") DataSize limit) {
        this.limit = Math.toIntExact(limit.toBytes());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        long declared = request.getContentLengthLong();
        if (declared > limit) {
            refuse(response);
            return;
        }
        // No declared length: a chunked body (HTTP/1.1) or one that simply runs to its end (HTTP/2), so it's capped by
        // reading. GET, HEAD and OPTIONS bodies are never read, and their streams (a WebSocket upgrade's included) are
        // left alone.
        if (declared < 0 && !SAFE_METHODS.contains(request.getMethod())) {
            byte[] body = request.getInputStream().readNBytes(limit + 1);
            if (body.length > limit) {
                refuse(response);
                return;
            }
            chain.doFilter(new Buffered(request, body), response);
            return;
        }
        chain.doFilter(request, response);
    }

    private static void refuse(HttpServletResponse response) throws IOException {
        response.setStatus(413);
        response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write("{\"code\":\"payload_too_large\",\"message\":\"That request is too large.\"}");
    }

    /** A chunked request whose body was read within the limit, replayed from memory with its length known. */
    private static final class Buffered extends HttpServletRequestWrapper {
        private final byte[] body;
        private final ServletInputStream stream;
        private BufferedReader reader;

        Buffered(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
            ByteArrayInputStream bytes = new ByteArrayInputStream(body);
            this.stream = new ServletInputStream() {
                @Override
                public int read() {
                    return bytes.read();
                }

                @Override
                public int read(byte[] buffer, int offset, int length) {
                    return bytes.read(buffer, offset, length);
                }

                @Override
                public boolean isFinished() {
                    return bytes.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new IllegalStateException("Not an async request: the body is already in memory");
                }
            };
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }

        @Override
        public ServletInputStream getInputStream() {
            return stream;
        }

        @Override
        public BufferedReader getReader() {
            if (reader == null) {
                String encoding = getCharacterEncoding();
                Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
                reader = new BufferedReader(new InputStreamReader(stream, charset));
            }
            return reader;
        }
    }
}
