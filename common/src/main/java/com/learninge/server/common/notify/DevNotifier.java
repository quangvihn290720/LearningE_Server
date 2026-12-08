package com.learninge.server.common.notify;

import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tin cho nhóm dev qua webhook (Discord, Slack), hai kênh:
 * <ul>
 *   <li>{@link Channel#ALERT}: lỗi, bảo mật, phải xử lý ({@code ALERT_WEBHOOK_URL})</li>
 *   <li>{@link Channel#NOTIFY}: bản tin, đăng ký, nội dung, để xem ({@code NOTIFY_WEBHOOK_URL}, thiếu thì dùng kênh
 *   trên)</li>
 * </ul>
 * Mỗi tin mở đầu bằng nhãn kênh ({@link Channel#tag()}) để phân biệt khi hai kênh dùng chung một URL.
 * Luật: không URL thì không gửi gì; mỗi loại tối đa một tin trong {@link #MIN_INTERVAL}; gửi trên luồng riêng, lỗi chỉ
 * ghi log mức WARN (ERROR sẽ làm {@code check.sh} báo động) và không bao giờ ném ra cho người gọi. Chỉ gửi số đếm: lớp
 * này còn che email, IP (v4, v6), UUID và chuỗi hex dài phòng khi lọt vào.
 */
public final class DevNotifier implements AutoCloseable {
    private static final Logger log = LoggerFactory.getLogger(DevNotifier.class);

    public static final Duration MIN_INTERVAL = Duration.ofMinutes(10);
    static final int MAX_LENGTH = 1900; // Discord nhận tối đa 2000 ký tự
    private static final int QUEUE = 32;
    private static final Duration CLOSE_WAIT = Duration.ofSeconds(10);
    private static final Pattern EMAIL = Pattern.compile("[^\\s@]+@[^\\s@]+\\.[^\\s@]+");
    private static final Pattern IPV4 = Pattern.compile("\\b\\d{1,3}(\\.\\d{1,3}){3}\\b");
    private static final Pattern IPV6 = Pattern.compile(
            "(?i)(?<![\\w:])(?:(?:[0-9a-f]{1,4}:){7}[0-9a-f]{1,4}"
                    + "|(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4})*)?::(?:[0-9a-f]{1,4}(?::[0-9a-f]{1,4})*)?)(?![\\w:])");
    private static final Pattern UUID = Pattern.compile(
            "(?i)\\b[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\b");
    private static final Pattern LONG_HEX = Pattern.compile("\\b[0-9a-fA-F]{24,}\\b");

    public enum Channel {
        ALERT("🚨 [Cảnh báo] "),
        NOTIFY("📢 [Tin] ");

        private final String tag;

        Channel(String tag) {
            this.tag = tag;
        }

        /**
         * Nhãn ở đầu tin của kênh, gồm cả khoảng trắng cuối.
         */
        public String tag() {
            return tag;
        }
    }

    private final String alertUrl;
    private final String notifyUrl;
    private final String label;
    private final WebhookSender sender;
    private final Clock clock;
    private final Executor executor;
    private final Map<String, Instant> lastSent = new HashMap<>();

    public DevNotifier(String alertUrl, String notifyUrl, String label, WebhookSender sender, Clock clock) {
        this(alertUrl, notifyUrl, label, sender, clock, null);
    }

    /**
     * @param executor nơi gửi; {@code null} là một luồng nền, hàng đợi có trần (test: {@code Runnable::run})
     */
    public DevNotifier(String alertUrl, String notifyUrl, String label, WebhookSender sender, Clock clock,
                       Executor executor) {
        this.alertUrl = valid(alertUrl, "ALERT_WEBHOOK_URL");
        String notify = valid(notifyUrl, "NOTIFY_WEBHOOK_URL");
        this.notifyUrl = notify != null ? notify : this.alertUrl;
        this.label = label == null || label.isBlank() ? "" : " " + label.strip();
        this.sender = sender;
        this.clock = clock;
        if (executor != null) {
            this.executor = executor;
        } else if (this.alertUrl != null || this.notifyUrl != null) {
            this.executor = new ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<>(QUEUE),
                    Thread.ofPlatform().name("dev-notify").daemon().factory(), new ThreadPoolExecutor.AbortPolicy());
        } else {
            this.executor = null;
        }
    }

    /**
     * Không gửi gì; dùng khi chưa cấu hình và trong test.
     */
    public static DevNotifier disabled() {
        return new DevNotifier(null, null, "", (url, text) -> {
        }, Clock.systemUTC());
    }

    public boolean enabled(Channel channel) {
        return url(channel) != null;
    }

    /**
     * Xếp một tin vào hàng gửi. Trả false nếu không gửi: kênh chưa cấu hình, cùng {@code type} đã gửi trong
     * {@link #MIN_INTERVAL}, hoặc hàng đợi đầy. Không bao giờ ném lỗi.
     */
    public boolean send(Channel channel, String type, String text) {
        String url = url(channel);
        if (url == null) {
            return false;
        }
        Instant now = clock.instant();
        synchronized (lastSent) {
            Instant last = lastSent.get(type);
            if (last != null && now.isBefore(last.plus(MIN_INTERVAL))) {
                log.info("dev_notify_skipped type={} reason=recent", type);
                return false;
            }
            if (lastSent.size() > 200) {
                lastSent.values().removeIf(at -> !now.isBefore(at.plus(MIN_INTERVAL)));
            }
            lastSent.put(type, now);
        }
        String message = format(channel, text);
        try {
            executor.execute(() -> deliver(url, type, message));
            return true;
        } catch (RejectedExecutionException full) {
            // Chưa gửi thì không tính là đã gửi: lần sau còn cơ hội.
            synchronized (lastSent) {
                lastSent.remove(type, now);
            }
            log.warn("dev_notify_dropped type={} reason=queue_full", type);
            return false;
        }
    }

    private void deliver(String url, String type, String message) {
        try {
            sender.send(url, message);
            log.info("dev_notify_sent type={}", type);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            // Chỉ tên lớp lỗi: thông điệp của vài lỗi HTTP có thể chứa URL (khóa webhook).
            log.warn("dev_notify_failed type={} error={}", type, e.getClass().getSimpleName());
        }
    }

    String format(Channel channel, String text) {
        String message = channel.tag() + "LearningE" + label + ": " + scrub(text == null ? "" : text.strip());
        if (message.length() <= MAX_LENGTH) {
            return message;
        }
        int cut = MAX_LENGTH - 1;
        if (Character.isHighSurrogate(message.charAt(cut - 1))) {
            cut--; // không cắt đôi một ký tự (emoji)
        }
        return message.substring(0, cut) + "…";
    }

    static String scrub(String text) {
        String out = EMAIL.matcher(text).replaceAll("[ẩn]");
        out = UUID.matcher(out).replaceAll("[ẩn]");
        // IPv4 trước: "::ffff:192.0.2.1" mà che IPv6 trước thì còn lộ ".0.2.1".
        out = IPV4.matcher(out).replaceAll("[ẩn]");
        out = IPV6.matcher(out).replaceAll("[ẩn]");
        return LONG_HEX.matcher(out).replaceAll("[ẩn]");
    }

    private String url(Channel channel) {
        return channel == Channel.ALERT ? alertUrl : notifyUrl;
    }

    private static String valid(String url, String name) {
        if (url == null || url.isBlank()) {
            return null;
        }
        String trimmed = url.strip();
        try {
            String scheme = URI.create(trimmed).getScheme();
            if (scheme != null && (scheme.toLowerCase(Locale.ROOT).equals("https")
                    || scheme.toLowerCase(Locale.ROOT).equals("http"))) {
                return trimmed;
            }
        } catch (IllegalArgumentException malformed) {
            // rơi xuống dưới
        }
        log.warn("{} không phải địa chỉ http(s), bỏ qua", name);
        return null;
    }

    /**
     * Chờ các tin đang xếp hàng gửi xong (tối đa 10 giây): lệnh {@code --ops} thoát ngay sau khi gửi.
     */
    @Override
    public void close() {
        if (executor instanceof ExecutorService service) {
            service.shutdown();
            try {
                if (!service.awaitTermination(CLOSE_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
                    log.warn("dev_notify_dropped reason=shutdown");
                    service.shutdownNow();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
