package com.learninge.server.common.notify;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Phát hiện "dồn dập": hơn {@code threshold} lần trong {@code window}. Báo đúng một lần khi vừa vượt ngưỡng; còn vượt
 * thì im, dịu xuống rồi vượt lại mới báo tiếp. Chỉ giữ {@code threshold + 1} mốc thời gian nên bộ nhớ có trần dù bị
 * dò mật khẩu ồ ạt.
 */
public final class BurstDetector {
    private final int threshold;
    private final Duration window;
    private final Deque<Instant> recent = new ArrayDeque<>();
    private boolean active;

    public BurstDetector(int threshold, Duration window) {
        if (threshold < 1) {
            throw new IllegalArgumentException("threshold phải ≥ 1");
        }
        this.threshold = threshold;
        this.window = window;
    }

    /**
     * Ghi một lần; trả true nếu đúng lần này làm vượt ngưỡng.
     */
    public synchronized boolean record(Instant now) {
        Instant start = now.minus(window);
        while (!recent.isEmpty() && !recent.peekFirst().isAfter(start)) {
            recent.pollFirst();
        }
        recent.addLast(now);
        if (recent.size() > threshold + 1) {
            recent.pollFirst();
        }
        boolean over = recent.size() > threshold;
        boolean fire = over && !active;
        active = over;
        return fire;
    }

    public int threshold() {
        return threshold;
    }

    public Duration window() {
        return window;
    }
}
