package com.learninge.server.insight.service;

import com.learninge.proto.internal.v1.Event;
import com.learninge.server.common.notify.BurstDetector;
import com.learninge.server.common.notify.CountBatch;
import com.learninge.server.common.notify.DevNotifier;
import com.learninge.server.common.notify.DevNotifier.Channel;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.LongSupplier;

/**
 * Báo nhóm dev từ luồng sự kiện: khóa tài khoản và sai mật khẩu dồn dập (kênh ALERT), tài khoản mới gộp 30 phút
 * (kênh NOTIFY, chỉ khi {@code NOTIFY_SIGNUPS=on}). Tin chỉ có số đếm, không bao giờ có bút danh hay gì của người
 * dùng.
 */
public final class DevAlerts {
    /**
     * Sự kiện cũ hơn (outbox dồn rồi mới tới, gửi lại) không còn là "ngay", không báo.
     */
    static final Duration STALE = Duration.ofMinutes(30);
    /**
     * Sai mật khẩu đếm theo lúc nhận, nên chỉ nhận sự kiện vừa xảy ra: một đợt outbox dồn tới cùng lúc không được
     * thành "dồn dập" giả.
     */
    static final Duration LOGIN_FAILURE_FRESH = Duration.ofMinutes(2);
    static final Duration SECURITY_WINDOW = Duration.ofMinutes(10);
    static final Duration SIGNUP_WINDOW = Duration.ofMinutes(30);

    private final DevNotifier notifier;
    private final Clock clock;
    private final boolean signups;
    private final LongSupplier signupsToday;
    private final CountBatch locks = new CountBatch(SECURITY_WINDOW, true);
    private final BurstDetector loginFailures;
    private final CountBatch newUsers = new CountBatch(SIGNUP_WINDOW, false);

    /**
     * @param signupsToday số tài khoản mới hôm nay (giờ Việt Nam), chỉ đọc lúc gửi tin
     */
    public DevAlerts(DevNotifier notifier, Clock clock, int loginFailureThreshold, boolean signups,
                     LongSupplier signupsToday) {
        this.notifier = notifier;
        this.clock = clock;
        this.loginFailures = new BurstDetector(loginFailureThreshold, SECURITY_WINDOW);
        this.signups = signups;
        this.signupsToday = signupsToday;
    }

    /**
     * Gọi sau khi một sự kiện được ghi lần đầu.
     */
    public void onRecorded(Event event) {
        Instant now = clock.instant();
        if (now.toEpochMilli() - event.getCreatedAtMs() > STALE.toMillis()) {
            return;
        }
        switch (event.getPayloadCase()) {
            case AUTH_LOCKED -> {
                if (notifier.enabled(Channel.ALERT)) {
                    locks.add(1, now);
                    flushLocks(now);
                }
            }
            case AUTH_LOGIN_FAILED -> {
                boolean fresh = now.toEpochMilli() - event.getCreatedAtMs() <= LOGIN_FAILURE_FRESH.toMillis();
                if (fresh && notifier.enabled(Channel.ALERT) && loginFailures.record(now)) {
                    notifier.send(Channel.ALERT, "auth.login_failed", String.format(
                            "Bảo mật: sai mật khẩu dồn dập, hơn %d lần trong %d phút (cả hệ thống)",
                            loginFailures.threshold(), SECURITY_WINDOW.toMinutes()));
                }
            }
            case USER_REGISTERED -> {
                if (signups && notifier.enabled(Channel.NOTIFY)) {
                    newUsers.add(1, now);
                }
            }
            default -> {
                // không báo
            }
        }
    }

    /**
     * Gửi phần đã dồn đủ lâu; chạy mỗi phút.
     */
    public void tick() {
        Instant now = clock.instant();
        flushLocks(now);
        long count = newUsers.poll(now);
        if (count == 0) {
            return;
        }
        boolean sent = false;
        try {
            sent = notifier.send(Channel.NOTIFY, "user.registered", String.format(
                    "+%d tài khoản mới trong %d phút (hôm nay: %d)",
                    count, SIGNUP_WINDOW.toMinutes(), signupsToday.getAsLong()));
        } finally {
            if (!sent) {
                newUsers.requeue(count); // kể cả khi MongoDB lỗi lúc đọc số hôm nay
            }
        }
    }

    private void flushLocks(Instant now) {
        long count = locks.poll(now);
        if (count == 0) {
            return;
        }
        String text = count == 1
                ? "Bảo mật: 1 tài khoản bị khóa tạm vì thử mật khẩu sai nhiều lần (auth.locked)"
                : String.format(
                        "Bảo mật: %d lần khóa tài khoản vì thử mật khẩu sai nhiều lần trong %d phút qua (auth.locked)",
                        count, SECURITY_WINDOW.toMinutes());
        if (!notifier.send(Channel.ALERT, "auth.locked", text)) {
            locks.requeue(count);
        }
    }
}
