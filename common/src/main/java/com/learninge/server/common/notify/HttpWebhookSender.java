package com.learninge.server.common.notify;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

/**
 * POST JSON {@code {"text": …, "content": …}}: Slack đọc {@code text}, Discord đọc {@code content}. Thời gian chờ
 * ngắn, không theo chuyển hướng. Không bao giờ ghi URL vào log (URL chứa khóa của webhook).
 */
public final class HttpWebhookSender implements WebhookSender {
    static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(3);
    static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(5);

    /**
     * Dựng ở lần gửi đầu: HttpClient mở ngay một luồng SelectorManager, mà mỗi context (7 trong chế độ gộp, máy 1 GB)
     * đều có một bộ gửi dù chưa cấu hình webhook.
     */
    private HttpClient http;

    synchronized HttpClient client() {
        if (http == null) {
            http = HttpClient.newBuilder()
                    .connectTimeout(CONNECT_TIMEOUT)
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
        }
        return http;
    }

    synchronized boolean started() {
        return http != null;
    }

    @Override
    public void send(String url, String text) throws IOException, InterruptedException {
        HttpRequest request =
                HttpRequest.newBuilder(URI.create(url))
                        .timeout(REQUEST_TIMEOUT)
                        .header("content-type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(body(text), StandardCharsets.UTF_8))
                        .build();
        int status = client().send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        if (status < 200 || status >= 300) {
            throw new IOException("webhook trả HTTP " + status);
        }
    }

    static String body(String text) {
        String quoted = quote(text);
        return "{\"text\":" + quoted + ",\"content\":" + quoted + "}";
    }

    static String quote(String text) {
        StringBuilder out = new StringBuilder(text.length() + 2).append('"');
        for (char c : text.toCharArray()) {
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        return out.append('"').toString();
    }
}
