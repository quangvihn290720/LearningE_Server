package com.learninge.server.admin;

import com.learninge.server.common.notify.BurstDetector;
import com.learninge.server.common.notify.DevNotifier;
import com.learninge.server.common.notify.DevNotifier.Channel;

import java.time.Clock;
import java.time.Duration;

/**
 * Báo nhóm dev về trang admin: đăng nhập sai dồn dập (kênh ALERT), "Đưa lên app" xong hay chưa được (kênh NOTIFY).
 * Không bao giờ gửi tên người đăng nhập hay IP.
 */
public class AdminAlerts {
    static final Duration WINDOW = Duration.ofMinutes(10);

    private final DevNotifier notifier;
    private final Clock clock;
    private final BurstDetector failures;

    public AdminAlerts(DevNotifier notifier, Clock clock, int failureThreshold) {
        this.notifier = notifier;
        this.clock = clock;
        this.failures = new BurstDetector(failureThreshold, WINDOW);
    }

    static AdminAlerts disabled() {
        return new AdminAlerts(DevNotifier.disabled(), Clock.systemUTC(), 10);
    }

    void loginFailed() {
        if (notifier.enabled(Channel.ALERT) && failures.record(clock.instant())) {
            notifier.send(Channel.ALERT, "admin.login_failed", String.format(
                    "Bảo mật: trang admin bị đăng nhập sai hơn %d lần trong %d phút",
                    failures.threshold(), WINDOW.toMinutes()));
        }
    }

    void published(int pull) {
        notifier.send(Channel.NOTIFY, "content.publish." + pull, String.format(
                "Đưa lên app: đã gộp PR #%d. Server tự lên bản mới trong khoảng 10 phút.", pull));
    }

    void publishFailed(int pull, String reason) {
        notifier.send(Channel.NOTIFY, "content.publish_failed." + pull,
                String.format("Đưa lên app chưa được (PR #%d): %s", pull, reason));
    }
}
