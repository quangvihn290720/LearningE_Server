package com.learninge.server.insight.service;

import com.learninge.server.common.notify.DevNotifier;
import com.learninge.server.common.notify.DevNotifier.Channel;
import com.learninge.server.common.ops.OpsCommand;
import com.learninge.server.common.time.VnTime;
import com.learninge.server.insight.store.AnalyticsStore;
import com.learninge.server.insight.store.AuditStore;

import java.io.PrintStream;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.List;

import org.bson.Document;
import org.springframework.boot.ApplicationArguments;

/**
 * {@code --ops=digest [--date=2026-12-06]}: bản tin một ngày (mặc định hôm qua, giờ Việt Nam) gửi kênh NOTIFY và in
 * ra. Cron gọi lúc 08:00. Chỉ số tổng hợp.
 */
public final class DigestCommand implements OpsCommand {
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final AnalyticsStore analytics;
    private final AuditStore audit;
    private final DevNotifier notifier;
    private final Clock clock;
    private final PrintStream out;

    public DigestCommand(AnalyticsStore analytics, AuditStore audit, DevNotifier notifier, Clock clock,
                         PrintStream out) {
        this.analytics = analytics;
        this.audit = audit;
        this.notifier = notifier;
        this.clock = clock;
        this.out = out;
    }

    @Override
    public String name() {
        return "digest";
    }

    @Override
    public void run(ApplicationArguments arguments) {
        List<String> dates = arguments.getOptionValues("date");
        LocalDate date = dates == null || dates.isEmpty()
                ? VnTime.date(clock.millis()).minusDays(1)
                : LocalDate.parse(dates.getFirst());
        Document day = analytics.between(date.toString(), date.toString()).stream().findFirst()
                .orElseGet(Document::new);
        Instant start = date.atStartOfDay(VnTime.ZONE).toInstant();
        Instant end = date.plusDays(1).atStartOfDay(VnTime.ZONE).toInstant();
        String text = text(date, day, audit.serverErrors(start, end));
        out.println(text);
        if (!notifier.enabled(Channel.NOTIFY)) {
            out.println("(chưa đặt NOTIFY_WEBHOOK_URL hay ALERT_WEBHOOK_URL: chỉ in ra)");
        } else {
            // Đóng context sau lệnh này sẽ chờ tin gửi xong (DevNotifier.close).
            notifier.send(Channel.NOTIFY, "digest", text);
        }
        out.flush();
    }

    static String text(LocalDate date, Document day, long serverErrors) {
        return "Bản tin ngày " + DAY.format(date) + "\n"
                + "Tài khoản: +" + n(day, "new_users") + " mới, " + n(day, "deleted_users") + " đã xóa\n"
                + "Người học hoạt động: " + n(day, "dau") + "\n"
                + "Thẻ đã ôn: " + n(day, "cards_reviewed") + ", quiz: " + n(day, "quiz_count")
                + ", đề thi: " + n(day, "exam_count") + "\n"
                + "XP: " + n(day, "xp_total") + "\n"
                + "Sai mật khẩu: " + n(day, "login_failed") + ", bị khóa: " + n(day, "locks") + "\n"
                + "Lỗi máy chủ (lời gọi từ app): " + serverErrors;
    }

    private static long n(Document day, String field) {
        return ((Number) day.getOrDefault(field, 0)).longValue();
    }
}
