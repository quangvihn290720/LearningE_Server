package com.learninge.server.common.notify;

import static org.assertj.core.api.Assertions.assertThat;

import com.learninge.server.common.testing.MutableClock;

import java.time.Duration;

import org.junit.jupiter.api.Test;

class BatchingTest {
    private final MutableClock clock = MutableClock.at("2026-12-07T01:00:00Z");

    @Test
    void leadingBatchSendsFirstAtOnceThenGroups() {
        CountBatch batch = new CountBatch(Duration.ofMinutes(10), true);
        assertThat(batch.poll(clock.instant())).isZero();
        batch.add(1, clock.instant());
        assertThat(batch.poll(clock.instant())).isEqualTo(1);

        clock.advance(Duration.ofMinutes(2));
        batch.add(1, clock.instant());
        batch.add(2, clock.instant());
        assertThat(batch.poll(clock.instant())).isZero();
        clock.advance(Duration.ofMinutes(8));
        assertThat(batch.poll(clock.instant())).isEqualTo(3);
        assertThat(batch.poll(clock.instant())).isZero();
    }

    @Test
    void trailingBatchWaitsFullWindowFromFirstPending() {
        CountBatch batch = new CountBatch(Duration.ofMinutes(30), false);
        batch.add(1, clock.instant());
        assertThat(batch.poll(clock.instant())).isZero();
        clock.advance(Duration.ofMinutes(20));
        batch.add(2, clock.instant());
        assertThat(batch.poll(clock.instant())).isZero();
        clock.advance(Duration.ofMinutes(10));
        assertThat(batch.poll(clock.instant())).isEqualTo(3);
        batch.add(0, clock.instant());
        assertThat(batch.poll(clock.instant().plus(Duration.ofHours(1)))).isZero();
    }

    @Test
    void burstFiresOnceWhenCrossingThreshold() {
        BurstDetector burst = new BurstDetector(20, Duration.ofMinutes(10));
        for (int i = 0; i < 20; i++) {
            assertThat(burst.record(clock.instant())).isFalse();
            clock.advance(Duration.ofSeconds(10));
        }
        assertThat(burst.record(clock.instant())).isTrue();
        // Còn dồn dập: không báo lại.
        for (int i = 0; i < 100; i++) {
            clock.advance(Duration.ofSeconds(1));
            assertThat(burst.record(clock.instant())).isFalse();
        }
    }

    @Test
    void burstFiresAgainOnlyAfterCalmingDown() {
        BurstDetector burst = new BurstDetector(3, Duration.ofMinutes(10));
        burst.record(clock.instant());
        burst.record(clock.instant());
        burst.record(clock.instant());
        assertThat(burst.record(clock.instant())).isTrue();
        clock.advance(Duration.ofMinutes(11));
        assertThat(burst.record(clock.instant())).isFalse(); // chỉ còn 1 lần trong cửa sổ: đã dịu
        burst.record(clock.instant());
        assertThat(burst.record(clock.instant())).isFalse();
        assertThat(burst.record(clock.instant())).isTrue();
    }

    @Test
    void slowFailuresNeverFire() {
        BurstDetector burst = new BurstDetector(20, Duration.ofMinutes(10));
        for (int i = 0; i < 500; i++) {
            assertThat(burst.record(clock.instant())).isFalse();
            clock.advance(Duration.ofSeconds(31));
        }
    }

    @Test
    void requeuedCountIsRetriedWithoutWaitingAgain() {
        CountBatch trailing = new CountBatch(Duration.ofMinutes(30), false);
        trailing.add(2, clock.instant());
        clock.advance(Duration.ofMinutes(30));
        assertThat(trailing.poll(clock.instant())).isEqualTo(2);
        trailing.requeue(2);
        trailing.add(1, clock.instant());
        clock.advance(Duration.ofMinutes(1));
        assertThat(trailing.poll(clock.instant())).isEqualTo(3);

        CountBatch leading = new CountBatch(Duration.ofMinutes(10), true);
        leading.add(1, clock.instant());
        assertThat(leading.poll(clock.instant())).isEqualTo(1);
        leading.requeue(1);
        assertThat(leading.poll(clock.instant())).isEqualTo(1);
    }
}
