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
    private Instant polledFirst;
    private Instant flushBeforePoll;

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
        polledFirst = firstPending;
        flushBeforePoll = lastFlush;
        pending = 0;
        firstPending = null;
        lastFlush = now;
        return count;
    }

    /**
     * Trả lại số vừa lấy ở {@link #poll} khi tin không gửi được (hàng đợi đầy, vừa gửi cùng loại): không mất số đếm,
     * lần {@code poll} sau thử lại như chưa từng lấy.
     */
    public synchronized void requeue(long count) {
        if (count <= 0) {
            return;
        }
        if (polledFirst != null && (firstPending == null || polledFirst.isBefore(firstPending))) {
            firstPending = polledFirst;
        }
        pending += count;
        lastFlush = flushBeforePoll;
        polledFirst = null;
    }

    public Duration window() {
        return window;
    }
}
