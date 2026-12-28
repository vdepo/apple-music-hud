package com.applemusichud;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Minimal Java 8 HTTP client backed by HttpURLConnection (zero external dependencies).
 */
final class SimpleHttp {
    private SimpleHttp() {}

    static final class Response {
        final int statusCode;
        final byte[] bodyBytes;

        Response(int statusCode, byte[] bodyBytes) {
            this.statusCode = statusCode;
            this.bodyBytes = bodyBytes;
        }

        int statusCode() {
            return statusCode;
        }

        byte[] bodyBytes() {
            return bodyBytes;
        }

        String bodyString() {
            return new String(bodyBytes, StandardCharsets.UTF_8);
        }
    }

    static Response send(
        String method,
        String urlStr,
        Map<String, String> headers,
        byte[] body,
        int connectTimeoutMs,
        int readTimeoutMs
    ) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(connectTimeoutMs);
        conn.setReadTimeout(readTimeoutMs);
        conn.setInstanceFollowRedirects(true);
        if (headers != null) {
            for (Map.Entry<String, String> entry : headers.entrySet()) {
                conn.setRequestProperty(entry.getKey(), entry.getValue());
            }
        }
        if (body != null) {
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(body.length);
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body);
            }
        } else if ("POST".equals(method) || "PUT".equals(method)) {
            conn.setDoOutput(true);
            conn.setFixedLengthStreamingMode(0);
            try (OutputStream out = conn.getOutputStream()) {
                // empty body
            }
        }
        int status = conn.getResponseCode();
        InputStream stream = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
        byte[] bytes = stream != null ? readAllBytes(stream) : new byte[0];
        conn.disconnect();
        return new Response(status, bytes);
    }

    static byte[] readAllBytes(InputStream in) throws IOException {
        try (InputStream s = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = s.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }
}
