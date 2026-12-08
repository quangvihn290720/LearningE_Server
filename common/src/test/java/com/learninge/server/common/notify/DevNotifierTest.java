package com.learninge.server.common.notify;

import static org.assertj.core.api.Assertions.assertThat;

import com.learninge.server.common.notify.DevNotifier.Channel;
import com.learninge.server.common.testing.MutableClock;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

class DevNotifierTest {
    private static final String ALERT = "https://alert.example/hook";
    private static final String NOTIFY = "https://notify.example/hook";

    private final MutableClock clock = MutableClock.at("2026-12-07T01:00:00Z");
    private final List<String> sent = new ArrayList<>();
    private final WebhookSender recording = (url, text) -> sent.add(url + " " + text);

    private DevNotifier notifier(String alert, String notify) {
        return new DevNotifier(alert, notify, "prod", recording, clock, Runnable::run);
    }

    @Test
    void sendsNothingWithoutUrl() {
        DevNotifier notifier = notifier(null, "  ");
        assertThat(notifier.enabled(Channel.ALERT)).isFalse();
        assertThat(notifier.enabled(Channel.NOTIFY)).isFalse();
        assertThat(notifier.send(Channel.ALERT, "a", "x")).isFalse();
        assertThat(notifier.send(Channel.NOTIFY, "b", "x")).isFalse();
        assertThat(sent).isEmpty();
        DevNotifier.disabled().close();
    }

    @Test
    void notifyFallsBackToAlertChannel() {
        DevNotifier notifier = notifier(ALERT, null);
        notifier.send(Channel.NOTIFY, "digest", "bản tin");
        assertThat(sent).containsExactly(ALERT + " 📢 [Tin] LearningE prod: bản tin");
    }

    @Test
    void channelsGoToTheirOwnUrl() {
        DevNotifier notifier = notifier(ALERT, NOTIFY);
        notifier.send(Channel.ALERT, "a", "lỗi");
        notifier.send(Channel.NOTIFY, "n", "tin");
        assertThat(sent).containsExactly(ALERT + " 🚨 [Cảnh báo] LearningE prod: lỗi",
                NOTIFY + " 📢 [Tin] LearningE prod: tin");
    }

    @Test
    void atMostOneMessagePerTypeInTenMinutes() {
        DevNotifier notifier = notifier(ALERT, null);
        assertThat(notifier.send(Channel.ALERT, "auth.locked", "1")).isTrue();
        clock.advance(Duration.ofMinutes(9));
        assertThat(notifier.send(Channel.ALERT, "auth.locked", "2")).isFalse();
        assertThat(notifier.send(Channel.ALERT, "other", "3")).isTrue();
        clock.advance(Duration.ofMinutes(1));
        assertThat(notifier.send(Channel.ALERT, "auth.locked", "4")).isTrue();
        assertThat(sent).extracting(s -> s.substring(s.length() - 1)).containsExactly("1", "3", "4");
    }

    @Test
    void senderFailureIsSwallowed() {
        DevNotifier notifier = new DevNotifier(ALERT, null, "", (url, text) -> {
            throw new java.io.IOException("down " + url);
        }, clock, Runnable::run);
        assertThat(notifier.send(Channel.ALERT, "a", "x")).isTrue();
    }

    @Test
    void rejectsNonHttpUrls() {
        DevNotifier notifier = notifier("file:///etc/passwd", "not a url");
        assertThat(notifier.enabled(Channel.ALERT)).isFalse();
        assertThat(notifier.enabled(Channel.NOTIFY)).isFalse();
    }

    @Test
    void scrubsIdentifiersThatSlipIn() {
        String text = DevNotifier.scrub(
                "a@b.vn từ 203.0.113.7, hmac 0123456789abcdef0123456789abcdef, lúc 08:00, PR #12");
        assertThat(text).doesNotContain("a@b.vn", "203.0.113.7", "0123456789abcdef").contains("08:00", "PR #12");
    }

    @Test
    void longMessagesAreCut() {
        DevNotifier notifier = notifier(ALERT, null);
        assertThat(notifier.format(Channel.ALERT, "x".repeat(5000))).hasSize(DevNotifier.MAX_LENGTH).endsWith("…");
    }

    @Test
    void realExecutorDeliversBeforeClose() {
        List<String> delivered = new java.util.concurrent.CopyOnWriteArrayList<>();
        DevNotifier notifier = new DevNotifier(ALERT, null, "", (url, text) -> delivered.add(text), clock);
        notifier.send(Channel.ALERT, "a", "một");
        notifier.close();
        assertThat(delivered).containsExactly("🚨 [Cảnh báo] LearningE: một");
    }

    @Test
    void noUrlMeansNoHttpClientAndNoThread() {
        long before = devNotifyThreads();
        HttpWebhookSender sender = new HttpWebhookSender();
        DevNotifier notifier = new DevNotifier(null, "", "prod", sender, clock);
        assertThat(notifier.send(Channel.ALERT, "a", "x")).isFalse();
        assertThat(notifier.send(Channel.NOTIFY, "b", "x")).isFalse();
        assertThat(sender.started()).isFalse();
        assertThat(devNotifyThreads()).isEqualTo(before);
        notifier.close();
    }

    @Test
    void configurationBuildsAnIdleNotifierWithoutUrl() {
        long before = devNotifyThreads();
        DevNotifier notifier = new NotifyConfiguration().devNotifier(
                new NotifyProperties(null, null, "dev", "off", 20, 10),
                new org.springframework.beans.factory.support.DefaultListableBeanFactory()
                        .getBeanProvider(java.time.Clock.class));
        assertThat(notifier.enabled(Channel.ALERT)).isFalse();
        assertThat(devNotifyThreads()).isEqualTo(before);
    }

    private static long devNotifyThreads() {
        return Thread.getAllStackTraces().keySet().stream().filter(t -> t.getName().equals("dev-notify")).count();
    }

    @Test
    void refusedByAFullQueueDoesNotCountAsSent() {
        List<Runnable> queued = new ArrayList<>();
        boolean[] full = {true};
        DevNotifier notifier = new DevNotifier(ALERT, null, "", recording, clock, task -> {
            if (full[0]) {
                throw new java.util.concurrent.RejectedExecutionException();
            }
            queued.add(task);
        });
        assertThat(notifier.send(Channel.ALERT, "auth.locked", "1")).isFalse();
        full[0] = false;
        assertThat(notifier.send(Channel.ALERT, "auth.locked", "2")).isTrue();
        assertThat(queued).hasSize(1);
    }

    @Test
    void formatIsNullSafeAndNeverSplitsAnEmoji() {
        DevNotifier notifier = notifier(ALERT, null);
        assertThat(notifier.format(Channel.NOTIFY, null)).isEqualTo("📢 [Tin] LearningE prod: ");
        String prefix = "🚨 [Cảnh báo] LearningE prod: ";
        String text = "x".repeat(DevNotifier.MAX_LENGTH - 2 - prefix.length()) + "😀😀😀";
        String cut = notifier.format(Channel.ALERT, text);
        assertThat(cut).endsWith("…").hasSizeLessThanOrEqualTo(DevNotifier.MAX_LENGTH);
        assertThat(Character.isHighSurrogate(cut.charAt(cut.length() - 2))).isFalse();
    }

    @Test
    void masksIpv6AndUuidButKeepsTimes() {
        String text = DevNotifier.scrub("từ 2001:db8:85a3:0:0:8a2e:370:7334 và fe80::1 và ::1, người "
                + "aaaaaaaa-0000-4000-8000-000000000001, lúc 08:00:00");
        assertThat(text).doesNotContain("2001:db8", "fe80", "::1", "aaaaaaaa-0000").contains("lúc 08:00:00");
        String mapped = DevNotifier.scrub("từ ::ffff:203.0.113.7 rồi");
        assertThat(mapped).doesNotContain("203", "113", ".0.", ".7").contains("[ẩn]");
    }

    @Test
    void signupsSettingAcceptsOnlyClearYes() {
        assertThat(new NotifyProperties(null, null, null, "on", 20, 10).signupsOn()).isTrue();
        assertThat(new NotifyProperties(null, null, null, " TRUE ", 20, 10).signupsOn()).isTrue();
        assertThat(new NotifyProperties(null, null, null, "bật", 20, 10).signupsOn()).isFalse();
        assertThat(new NotifyProperties(null, null, null, null, 20, 10).signupsOn()).isFalse();
    }
}
