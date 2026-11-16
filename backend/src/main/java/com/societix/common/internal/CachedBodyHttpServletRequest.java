package com.societix.common.internal;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;

import org.springframework.util.StringUtils;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

/**
 * A request wrapper that fully buffers the request body <strong>once</strong> and then replays it
 * to every reader, so the {@link RateLimitFilter} can inspect the body (to extract the submitted
 * email) and the downstream controller can still read the exact same bytes.
 *
 * <p>Unlike Spring's {@code ContentCachingRequestWrapper} — which only <em>records</em> bytes as a
 * single downstream reader consumes them and cannot serve them again — this wrapper reads the whole
 * body into memory in its constructor and hands out fresh {@link ServletInputStream}/
 * {@link BufferedReader} views backed by that buffer on each call. Bodies on these endpoints are
 * small auth payloads, so full buffering is cheap and bounded by the servlet container's own
 * max-post limits.
 */
final class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {

    private final byte[] body;

    CachedBodyHttpServletRequest(HttpServletRequest request) throws IOException {
        super(request);
        this.body = request.getInputStream().readAllBytes();
    }

    /** @return the buffered body bytes (never {@code null}). */
    byte[] body() {
        return body;
    }

    @Override
    public ServletInputStream getInputStream() {
        ByteArrayInputStream source = new ByteArrayInputStream(body);
        return new ServletInputStream() {
            @Override
            public boolean isFinished() {
                return source.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener readListener) {
                throw new UnsupportedOperationException("async reads are not supported on the cached body");
            }

            @Override
            public int read() {
                return source.read();
            }
        };
    }

    @Override
    public BufferedReader getReader() {
        Charset charset = resolveCharset();
        return new BufferedReader(new InputStreamReader(new ByteArrayInputStream(body), charset));
    }

    private Charset resolveCharset() {
        String encoding = getCharacterEncoding();
        if (StringUtils.hasText(encoding)) {
            try {
                return Charset.forName(encoding);
            } catch (RuntimeException ignored) {
                // Fall through to the default below.
            }
        }
        return StandardCharsets.UTF_8;
    }
}
