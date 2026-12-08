package com.learninge.server.insight.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.learninge.proto.internal.v1.AuthLocked;
import com.learninge.proto.internal.v1.AuthLoginFailed;
import com.learninge.proto.internal.v1.AuthScope;
import com.learninge.proto.internal.v1.Event;
import com.learninge.proto.internal.v1.UserRegistered;
import com.learninge.server.common.notify.DevNotifier;
import com.learninge.server.common.testing.MutableClock;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.bson.Document;
import org.junit.jupiter.api.Test;

/**
 * N-02, N-04: gộp, không lặp, ngưỡng; và không tin nào mang dữ liệu người dùng.
 */
class DevAlertsTest {
    /**
     * Không phải hex, để bộ che chuỗi hex của DevNotifier không che hộ: kiểm chính DevAlerts không đưa nó vào tin.
     */
    private static final String HMAC = "nguoi-dung-bi-mat-khong-duoc-lo";
    private static final String ALERT = "https://alert.example/hook";
    private static final String NOTIFY = "https://notify.example/hook";

    private final MutableClock clock = MutableClock.at("2026-12-07T01:00:00Z");
    private final List<String> alerts = new ArrayList<>();
    private final List<String> notices = new ArrayList<>();
    private final DevNotifier notifier = new DevNotifier(ALERT, NOTIFY, "prod",
            (url, text) -> (url.equals(ALERT) ? alerts : notices).add(text), clock, Runnable::run);

    private DevAlerts alerts(boolean signups) {
        return new DevAlerts(notifier, clock, 20, signups, () -> 12);
    }

    private Event.Builder event(String type) {
        return Event.newBuilder().setEventId(UUID.randomUUID().toString()).setType(type).setSource("auth")
                .setCreatedAtMs(clock.millis());
    }

    private Event locked() {
        return event("auth.locked").setAuthLocked(AuthLocked.newBuilder().setScope(AuthScope.AUTH_SCOPE_LOGIN)
                .setLockLevel(1).setLockSeconds(300).setUserHmac(HMAC)).build();
    }

    private Event failed() {
        return event("auth.login_failed").setAuthLoginFailed(AuthLoginFailed.newBuilder()
                .setScope(AuthScope.AUTH_SCOPE_LOGIN).setUserHmac(HMAC)).build();
    }

    private Event registered() {
        return event("user.registered").setUserRegistered(UserRegistered.newBuilder().setUserHmac(HMAC)).build();
    }

    @Test
    void firstLockIsReportedAtOnceThenGroupedForTenMinutes() {
        DevAlerts dev = alerts(false);
        dev.onRecorded(locked());
        assertThat(alerts).hasSize(1).first().asString().contains("1 tài khoản bị khóa");

        clock.advance(Duration.ofMinutes(1));
        dev.onRecorded(locked());
        dev.onRecorded(locked());
        dev.onRecorded(locked());
        dev.tick();
        assertThat(alerts).hasSize(1);

        clock.advance(Duration.ofMinutes(9));
        dev.tick();
        assertThat(alerts).hasSize(2).last().asString().contains("3 lần khóa tài khoản", "10 phút");
        dev.tick();
        assertThat(alerts).hasSize(2);
    }

    @Test
    void loginFailureBurstIsReportedOncePerBurst() {
        DevAlerts dev = alerts(false);
        for (int i = 0; i < 20; i++) {
            dev.onRecorded(failed());
            clock.advance(Duration.ofSeconds(5));
        }
        assertThat(alerts).isEmpty();
        dev.onRecorded(failed());
        assertThat(alerts).hasSize(1).first().asString().contains("hơn 20 lần trong 10 phút");
        for (int i = 0; i < 200; i++) {
            clock.advance(Duration.ofSeconds(5));
            dev.onRecorded(failed());
        }
        assertThat(alerts).hasSize(1);
    }

    @Test
    void signupsAreSilentUnlessTurnedOn() {
        DevAlerts dev = alerts(false);
        dev.onRecorded(registered());
        clock.advance(Duration.ofHours(1));
        dev.tick();
        assertThat(notices).isEmpty();
    }

    @Test
    void signupsAreGroupedOverThirtyMinutes() {
        DevAlerts dev = alerts(true);
        dev.onRecorded(registered());
        clock.advance(Duration.ofMinutes(10));
        dev.onRecorded(registered());
        dev.onRecorded(registered());
        dev.tick();
        assertThat(notices).isEmpty();
        clock.advance(Duration.ofMinutes(20));
        dev.tick();
        assertThat(notices).containsExactly("📢 [Tin] LearningE prod: +3 tài khoản mới trong 30 phút (hôm nay: 12)");
        assertThat(alerts).isEmpty();
    }

    @Test
    void oldEventsFromABacklogAreNotReported() {
        DevAlerts dev = alerts(true);
        Event old = locked().toBuilder().setCreatedAtMs(clock.millis() - Duration.ofHours(2).toMillis()).build();
        dev.onRecorded(old);
        clock.advance(Duration.ofHours(1));
        dev.tick();
        assertThat(alerts).isEmpty();
    }

    @Test
    void nothingIsDoneWithoutWebhook() {
        DevAlerts dev = new DevAlerts(DevNotifier.disabled(), clock, 1, true, () -> {
            throw new AssertionError("không được đọc số liệu khi không gửi");
        });
        dev.onRecorded(locked());
        dev.onRecorded(failed());
        dev.onRecorded(failed());
        dev.onRecorded(registered());
        clock.advance(Duration.ofHours(1));
        dev.tick();
    }

    @Test
    void noMessageCarriesUserData() {
        DevAlerts dev = new DevAlerts(notifier, clock, 2, true, () -> 1);
        for (int i = 0; i < 5; i++) {
            dev.onRecorded(locked());
            dev.onRecorded(failed());
            dev.onRecorded(registered());
            clock.advance(Duration.ofMinutes(11));
            dev.tick();
        }
        String digest = DigestCommand.text(java.time.LocalDate.parse("2026-12-06"),
                new Document("new_users", 3).append("dau", 2), 1);
        List<String> all = new ArrayList<>(alerts);
        all.addAll(notices);
        all.add(digest);
        assertThat(alerts).isNotEmpty();
        assertThat(notices).isNotEmpty();
        for (String message : all) {
            assertThat(message).doesNotContain(HMAC, "nguoi-dung", "[ẩn]", "@");
        }
    }

    @Test
    void failedLoginsFromABacklogDoNotLookLikeABurst() {
        DevAlerts dev = alerts(false);
        long fiveMinutesAgo = clock.millis() - Duration.ofMinutes(5).toMillis();
        for (int i = 0; i < 50; i++) {
            dev.onRecorded(failed().toBuilder().setCreatedAtMs(fiveMinutesAgo + i * 1000L).build());
        }
        assertThat(alerts).isEmpty();
        for (int i = 0; i < 21; i++) {
            dev.onRecorded(failed().toBuilder().setCreatedAtMs(clock.millis() - 60_000).build());
        }
        assertThat(alerts).hasSize(1);
    }

    @Test
    void countsRefusedBySenderAreKeptForTheNextTry() {
        boolean[] full = {true};
        DevNotifier flaky = new DevNotifier(ALERT, NOTIFY, "prod",
                (url, text) -> (url.equals(ALERT) ? alerts : notices).add(text), clock, task -> {
                    if (full[0]) {
                        throw new java.util.concurrent.RejectedExecutionException();
                    }
                    task.run();
                });
        DevAlerts dev = new DevAlerts(flaky, clock, 20, true, () -> 9);
        dev.onRecorded(locked());
        dev.onRecorded(registered());
        dev.onRecorded(registered());
        clock.advance(Duration.ofMinutes(30));
        dev.tick();
        assertThat(alerts).isEmpty();
        assertThat(notices).isEmpty();

        full[0] = false;
        clock.advance(Duration.ofMinutes(1));
        dev.tick();
        assertThat(alerts).singleElement().asString().contains("1 tài khoản bị khóa");
        assertThat(notices).singleElement().asString().contains("+2 tài khoản mới");
    }

    @Test
    void signupCountSurvivesAFailedTodayLookup() {
        boolean[] mongoDown = {true};
        DevAlerts dev = new DevAlerts(notifier, clock, 20, true, () -> {
            if (mongoDown[0]) {
                throw new IllegalStateException("MongoDB không trả lời");
            }
            return 5;
        });
        dev.onRecorded(registered());
        dev.onRecorded(registered());
        clock.advance(Duration.ofMinutes(30));
        org.assertj.core.api.Assertions.assertThatThrownBy(dev::tick).isInstanceOf(IllegalStateException.class);
        assertThat(notices).isEmpty();

        mongoDown[0] = false;
        clock.advance(Duration.ofMinutes(1));
        dev.tick();
        assertThat(notices).containsExactly("📢 [Tin] LearningE prod: +2 tài khoản mới trong 30 phút (hôm nay: 5)");
    }
}
