package com.learninge.server.admin;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ServerWebExchange;
import org.springframework.web.server.WebFilter;
import org.springframework.web.server.WebFilterChain;

import reactor.core.publisher.Mono;

/**
 * Chỉ nhận yêu cầu đi qua Caddy (đã đăng nhập): Caddy gửi kèm {@link #PROXY_TOKEN} và tên người dùng. Yêu cầu ghi phải
 * có {@link #REQUESTED_WITH}; trình duyệt không cho trang khác tự đặt header này, nên trang lạ không gửi thay được.
 */
public class AdminGuard implements WebFilter {
    static final String PROXY_TOKEN = "X-Admin-Proxy-Token";
    static final String USER = "X-Admin-User";
    static final String REQUESTED_WITH = "X-Requested-With";
    static final String USER_ATTRIBUTE = "admin.user";

    private final byte[] proxyToken;

    public AdminGuard(String proxyToken) {
        this.proxyToken = proxyToken.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public Mono<Void> filter(ServerWebExchange exchange, WebFilterChain chain) {
        var headers = exchange.getRequest().getHeaders();
        String given = headers.getFirst(PROXY_TOKEN);
        if (given == null || !MessageDigest.isEqual(proxyToken, given.getBytes(StandardCharsets.UTF_8))) {
            return reject(exchange, HttpStatus.FORBIDDEN);
        }
        HttpMethod method = exchange.getRequest().getMethod();
        boolean reads = method == HttpMethod.GET || method == HttpMethod.HEAD;
        if (!reads && !"learninge-admin".equals(headers.getFirst(REQUESTED_WITH))) {
            return reject(exchange, HttpStatus.FORBIDDEN);
        }
        String user = headers.getFirst(USER);
        exchange.getAttributes().put(USER_ATTRIBUTE, user == null || user.isBlank() ? "?" : user);
        return chain.filter(exchange);
    }

    private static Mono<Void> reject(ServerWebExchange exchange, HttpStatus status) {
        exchange.getResponse().setStatusCode(status);
        return exchange.getResponse().setComplete();
    }
}
