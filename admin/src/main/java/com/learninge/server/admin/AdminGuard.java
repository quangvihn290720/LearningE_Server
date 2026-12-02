package com.learninge.server.admin;

import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Optional;
import java.util.Set;

import org.springframework.http.HttpCookie;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;

import reactor.core.publisher.Mono;

/**
 * Ba lớp chặn, theo thứ tự:
 * <ol>
 *   <li>Chỉ nhận yêu cầu đi qua Caddy: Caddy gửi kèm {@link #PROXY_TOKEN}.</li>
 *   <li>Phải đăng nhập (cookie {@link #COOKIE}), trừ trang đăng nhập và tệp tĩnh của nó.</li>
 *   <li>Yêu cầu ghi phải có {@link #REQUESTED_WITH}; trình duyệt không cho trang khác tự đặt header này.</li>
 * </ol>
 */
public class AdminGuard implements WebFilter {
    static final String PROXY_TOKEN = "X-Admin-Proxy-Token";
    static final String REQUESTED_WITH = "X-Requested-With";
    static final String COOKIE = "learninge_admin";
    static final String USER_ATTRIBUTE = "admin.user";
    private static final Set<String> PUBLIC = Set.of("/login.html", "/login.js", "/app.css", "/fonts/lexend.ttf",
            "/api/login", "/api/logout");

    private final byte[] proxyToken;
    private final AdminAuth auth;

    public AdminGuard(String proxyToken, AdminAuth auth) {
        this.proxyToken = proxyToken.getBytes(StandardCharsets.UTF_8);
        this.auth = auth;
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        ServerHttpRequest request = exchange.getRequest();
        String given = request.getHeaders().getFirst(PROXY_TOKEN);
        if (given == null || !MessageDigest.isEqual(proxyToken, given.getBytes(StandardCharsets.UTF_8))) {
            return status(exchange, HttpStatus.FORBIDDEN);
        }
        HttpMethod method = request.getMethod();
        boolean reads = method == HttpMethod.GET || method == HttpMethod.HEAD;
        if (!reads && !"learninge-admin".equals(request.getHeaders().getFirst(REQUESTED_WITH))) {
            return status(exchange, HttpStatus.FORBIDDEN);
        }
        String path = request.getPath().pathWithinApplication().value();
        if (PUBLIC.contains(path)) {
            return chain.filter(exchange);
        }
        HttpCookie cookie = request.getCookies().getFirst(COOKIE);
        Optional<String> user = auth.user(cookie == null ? null : cookie.getValue());
        if (user.isEmpty()) {
            if (path.startsWith("/api/") || !reads) {
                exchange.getResponse().getHeaders().setContentType(MediaType.APPLICATION_JSON);
                exchange.getResponse().setStatusCode(HttpStatus.UNAUTHORIZED);
                byte[] body = "{\"errors\":[\"Phiên đăng nhập đã hết, đăng nhập lại\"]}".getBytes(StandardCharsets.UTF_8);
                return exchange.getResponse().writeWith(Mono.just(exchange.getResponse().bufferFactory().wrap(body)));
            }
            exchange.getResponse().setStatusCode(HttpStatus.SEE_OTHER);
            exchange.getResponse().getHeaders().setLocation(URI.create("/login.html"));
            return exchange.getResponse().setComplete();
        }
        exchange.getAttributes().put(USER_ATTRIBUTE, user.get());
        return chain.filter(exchange);
    }

    /**
     * IP của người dùng: Caddy đặt {@code X-Forwarded-For}; chỉ Caddy gọi tới được nên tin phần tử cuối.
     */
    static String clientIp(ServerHttpRequest request) {
        String forwarded = request.getHeaders().getFirst("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            return forwarded.substring(forwarded.lastIndexOf(',') + 1).strip();
        }
        InetSocketAddress remote = request.getRemoteAddress();
        return remote == null ? "unknown" : remote.getAddress().getHostAddress();
    }

    private static Mono<Void> status(ServerWebExchange exchange, HttpStatus status) {
        exchange.getResponse().setStatusCode(status);
        return exchange.getResponse().setComplete();
    }
}
