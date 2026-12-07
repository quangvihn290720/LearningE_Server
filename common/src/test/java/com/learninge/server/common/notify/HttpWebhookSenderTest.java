package com.learninge.server.common.notify;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class HttpWebhookSenderTest {
    private HttpServer server;
    private final AtomicReference<String> body = new AtomicReference<>();
    private volatile int status = 204;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/hook", exchange -> {
            body.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
        });
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private String url() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";
    }

    @Test
    void postsJsonForSlackAndDiscord() throws Exception {
        new HttpWebhookSender().send(url(), "dòng 1\n\"trích\" \\ hết");
        assertThat(body.get()).isEqualTo(
                "{\"text\":\"dòng 1\\n\\\"trích\\\" \\\\ hết\",\"content\":\"dòng 1\\n\\\"trích\\\" \\\\ hết\"}");
    }

    @Test
    void errorStatusThrowsWithoutUrl() {
        status = 404;
        assertThatThrownBy(() -> new HttpWebhookSender().send(url(), "x"))
                .isInstanceOf(IOException.class)
                .hasMessageNotContaining("127.0.0.1");
    }

    @Test
    void escapesControlCharacters() {
        assertThat(HttpWebhookSender.quote("a\tb\u0001")).isEqualTo("\"a\\tb\\u0001\"");
    }
}
