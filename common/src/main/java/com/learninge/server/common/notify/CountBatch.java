package com.learninge.server.common.notify;

import java.time.Duration;
import java.time.Instant;

/**
 * Gộp nhiều lần cùng loại thành một tin, tối đa một tin mỗi {@code window}.
 *
 * <p>{@code leading}: lần đầu gửi ngay, các lần sau trong {@code window} dồn lại (báo bảo mật). Không thì đợi đủ
 * {@code window} kể từ lần đầu chưa gửi rồi mới gửi một tin tổng (tài khoản mới).
 */
public final class CountBatch {
    private final Duration window;
    private final boolean leading;
    private long pending;
    private Instant firstPending;
    private Instant lastFlush;

    public CountBatch(Duration window, boolean leading) {
        this.window = window;
        this.leading = leading;
    }

    public synchronized void add(long count, Instant now) {
        if (count <= 0) {
            return;
        }
        if (pending == 0) {
            firstPending = now;
        }
        pending += count;
    }

    /**
     * Số cần báo lúc này (và xóa khỏi hàng chờ), hoặc 0 nếu chưa tới lúc.
     */
    public synchronized long poll(Instant now) {
        if (pending == 0) {
            return 0;
        }
        boolean due = leading
                ? lastFlush == null || !now.isBefore(lastFlush.plus(window))
                : !now.isBefore(firstPending.plus(window));
        if (!due) {
            return 0;
        }
        long count = pending;
        pending = 0;
        firstPending = null;
        lastFlush = now;
        return count;
    }

    public Duration window() {
        return window;
    }
}
