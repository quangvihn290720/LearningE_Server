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
        assertThat(sent).containsExactly(ALERT + " LearningE prod: bản tin");
    }

    @Test
    void channelsGoToTheirOwnUrl() {
        DevNotifier notifier = notifier(ALERT, NOTIFY);
        notifier.send(Channel.ALERT, "a", "lỗi");
        notifier.send(Channel.NOTIFY, "n", "tin");
        assertThat(sent).containsExactly(ALERT + " LearningE prod: lỗi", NOTIFY + " LearningE prod: tin");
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
        assertThat(notifier.format("x".repeat(5000))).hasSize(DevNotifier.MAX_LENGTH).endsWith("…");
    }

    @Test
    void realExecutorDeliversBeforeClose() {
        List<String> delivered = new java.util.concurrent.CopyOnWriteArrayList<>();
        DevNotifier notifier = new DevNotifier(ALERT, null, "", (url, text) -> delivered.add(text), clock);
        notifier.send(Channel.ALERT, "a", "một");
        notifier.close();
        assertThat(delivered).containsExactly("LearningE: một");
    }
}
