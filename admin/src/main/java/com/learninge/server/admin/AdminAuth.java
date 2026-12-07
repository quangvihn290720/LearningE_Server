package com.learninge.server.admin;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Base64;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/**
 * Đăng nhập trang admin: mật khẩu bcrypt trong {@code admin-users}, phiên là cookie ký HMAC. Không lưu phiên ở server:
 * đổi mật khẩu hoặc xóa người trong tệp là phiên của người đó hết hiệu lực ngay, đổi khóa proxy là đăng xuất tất cả.
 */
public class AdminAuth {
    public static final Duration SESSION = Duration.ofDays(7);
    static final int FAILURES_PER_MINUTE = 5;
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();
    /**
     * So một mật khẩu với băm giả khi tên không có, để thời gian trả lời không lộ tên nào tồn tại.
     */
    private static final String DUMMY = "$2a$14$AJdzPDaIuMc3odQ4Jau0sOnSILoqdJows8VvjZHrRHUVoqV9UJBNS";

    private final Path usersFile;
    private final byte[] key;
    private final Clock clock;
    private final Runnable onFailure;
    private final BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder();
    private final Map<String, Deque<Instant>> failures = new ConcurrentHashMap<>();
    private volatile Map<String, String> users = Map.of();
    private volatile FileTime loaded;

    public AdminAuth(Path usersFile, String proxyToken, Clock clock) {
        this(usersFile, proxyToken, clock, () -> {
        });
    }

    /**
     * @param onFailure gọi mỗi lần sai mật khẩu (không kèm tên, IP), để báo khi bị dò dồn dập
     */
    public AdminAuth(Path usersFile, String proxyToken, Clock clock, Runnable onFailure) {
        this.usersFile = usersFile;
        this.key = hmac(proxyToken.getBytes(StandardCharsets.UTF_8), "learninge-admin-session");
        this.clock = clock;
        this.onFailure = onFailure;
    }

    /**
     * Kết quả đăng nhập: cookie khi đúng, hoặc số giây phải chờ khi sai quá nhiều.
     */
    public record Login(Optional<String> cookie, long retryAfterSeconds) {
    }

    public Login login(String user, String password, String ip) {
        if (blocked(ip) > 0) {
            return new Login(Optional.empty(), blocked(ip));
        }
        String hash = users().get(user == null ? "" : user.strip());
        boolean ok = bcrypt.matches(password == null ? "" : password, hash == null ? DUMMY : hash) && hash != null;
        if (!ok) {
            recordFailure(ip);
            onFailure.run();
            return new Login(Optional.empty(), 0);
        }
        failures.remove(ip);
        return new Login(Optional.of(issue(user.strip(), hash)), 0);
    }

    private synchronized void recordFailure(String ip) {
        failures.computeIfAbsent(ip, k -> new ArrayDeque<>()).addLast(clock.instant());
    }

    /**
     * Số giây còn bị chặn vì sai mật khẩu quá {@value #FAILURES_PER_MINUTE} lần trong một phút.
     */
    synchronized long blocked(String ip) {
        Deque<Instant> recent = failures.get(ip);
        if (recent == null) {
            return 0;
        }
        Instant minuteAgo = clock.instant().minus(Duration.ofMinutes(1));
        while (!recent.isEmpty() && recent.peekFirst().isBefore(minuteAgo)) {
            recent.pollFirst();
        }
        if (recent.size() < FAILURES_PER_MINUTE) {
            return 0;
        }
        return Math.max(1, Duration.between(minuteAgo, recent.peekFirst()).toSeconds());
    }

    /**
     * Tên người dùng của cookie, nếu chữ ký đúng, chưa hết hạn và mật khẩu của người đó chưa đổi.
     */
    public Optional<String> user(String cookie) {
        if (cookie == null) {
            return Optional.empty();
        }
        String[] parts = cookie.split("\\.");
        if (parts.length != 2) {
            return Optional.empty();
        }
        byte[] payload;
        try {
            payload = B64D.decode(parts[0]);
            if (!MessageDigest.isEqual(B64D.decode(parts[1]), hmac(key, parts[0]))) {
                return Optional.empty();
            }
        } catch (IllegalArgumentException malformed) {
            return Optional.empty();
        }
        String[] fields = new String(payload, StandardCharsets.UTF_8).split("\\|");
        if (fields.length != 3 || !fields[1].matches("[0-9]{1,12}")
                || clock.instant().getEpochSecond() > Long.parseLong(fields[1])) {
            return Optional.empty();
        }
        String hash = users().get(fields[0]);
        if (hash == null || !fields[2].equals(fingerprint(hash))) {
            return Optional.empty();
        }
        return Optional.of(fields[0]);
    }

    private String issue(String user, String hash) {
        long expires = clock.instant().plus(SESSION).getEpochSecond();
        String payload = B64.encodeToString((user + "|" + expires + "|" + fingerprint(hash))
                .getBytes(StandardCharsets.UTF_8));
        return payload + "." + B64.encodeToString(hmac(key, payload));
    }

    private String fingerprint(String hash) {
        return B64.encodeToString(hmac(key, hash)).substring(0, 16);
    }

    /**
     * Đọc lại tệp mỗi khi nó đổi, nên thêm người không cần khởi động lại.
     */
    Map<String, String> users() {
        try {
            FileTime modified = Files.getLastModifiedTime(usersFile);
            if (!modified.equals(loaded)) {
                Map<String, String> read = new HashMap<>();
                for (String line : Files.readAllLines(usersFile)) {
                    String[] parts = line.strip().split("\\s+");
                    if (parts.length == 2 && parts[1].startsWith("$2")) {
                        read.put(parts[0], parts[1]);
                    }
                }
                users = Map.copyOf(read);
                loaded = modified;
            }
        } catch (IOException e) {
            if (!Files.exists(usersFile)) {
                return Map.of();
            }
            throw new UncheckedIOException(e);
        }
        return users;
    }

    private static byte[] hmac(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
