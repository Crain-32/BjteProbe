package dev.crain.bjteprobe.core;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** A cancellation check site: an interrupt becomes {@link Cancellation.Cancelled}, once, and is consumed. */
class CancellationTest {
    @Test
    void anUninterruptedCheckPasses() {
        Cancellation.check();
        assertThat(Cancellation.pending()).isFalse();
    }

    @Test
    void anInterruptIsThrownOnceAndConsumed() {
        Thread.currentThread().interrupt();
        assertThat(Cancellation.pending()).isTrue();
        assertThatThrownBy(Cancellation::check).isInstanceOf(Cancellation.Cancelled.class).hasNoCause();
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
        Cancellation.check();
    }

    @Test
    void aCancelIsNoFailure() {
        assertThat(new Cancellation.Cancelled().getStackTrace()).isEmpty();
        assertThatThrownBy(() -> Cancellation.rethrowIfCancelled(new Cancellation.Cancelled())).isInstanceOf(Cancellation.Cancelled.class);
        Cancellation.rethrowIfCancelled(new IllegalStateException("a failure"));
    }

    /** Off in a build that isn't the test build's injection, as here: asking for it says how to turn it on. */
    @Test
    void injectionIsOffUnlessAsked() {
        assertThat(Cancellation.injectable()).isFalse();
        assertThatThrownBy(() -> Cancellation.injectAfter(1)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bjteprobe.cancellation.inject");
        assertThat(Cancellation.checked()).isZero();
    }

    /** A test's clock: the expiry runs when the test says. */
    private static final class ManualTimer implements Cancellation.Timer {
        Runnable expire;
        boolean cancelled;

        @Override
        public Runnable schedule(long seconds, Runnable expire) {
            this.expire = expire;
            return () -> cancelled = true;
        }
    }

    @Test
    void anExpiredDeadlineTimesOutAtTheNextCheck() {
        ManualTimer timer = new ManualTimer();
        try (Cancellation.Deadline deadline = Cancellation.Deadline.arm(60, timer)) {
            Cancellation.check();
            timer.expire.run();
            assertThat(deadline.expired()).isTrue();
            assertThatThrownBy(Cancellation::check).isInstanceOf(Cancellation.TimedOut.class)
                    .isInstanceOf(Cancellation.Cancelled.class).satisfies(e -> assertThat(((Cancellation.TimedOut) e).seconds()).isEqualTo(60));
            Cancellation.check();
        }
        assertThat(timer.cancelled).isTrue();
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
    }

    @Test
    void aCancelUnderADeadlineIsACancel() {
        ManualTimer timer = new ManualTimer();
        try (Cancellation.Deadline deadline = Cancellation.Deadline.arm(5, timer)) {
            assertThat(deadline.seconds()).isEqualTo(5);
            Thread.currentThread().interrupt();
            assertThatThrownBy(Cancellation::check).isExactlyInstanceOf(Cancellation.Cancelled.class);
        }
    }

    /** An expiry no check site saw is taken back when the deadline closes, and one after it does nothing. */
    @Test
    void aLateExpiryLeavesNoInterrupt() {
        ManualTimer timer = new ManualTimer();
        Cancellation.Deadline deadline = Cancellation.Deadline.arm(5, timer);
        timer.expire.run();
        deadline.close();
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
        timer.expire.run();
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
        Cancellation.check();
    }

    @Test
    void noDeadlineForZero() {
        ManualTimer timer = new ManualTimer();
        try (Cancellation.Deadline deadline = Cancellation.Deadline.arm(0, timer)) {
            assertThat(timer.expire).isNull();
            assertThat(deadline.expired()).isFalse();
        }
    }

    /** The JDK's scheduler: a one-second deadline on a loop of check sites stops it. */
    @Test
    void theSystemDeadlineStopsALoop() {
        long started = System.nanoTime();
        assertThatThrownBy(() -> {
            try (Cancellation.Deadline deadline = Cancellation.Deadline.arm(1)) {
                while (!deadline.expired() || true) {
                    Cancellation.check();
                    Thread.onSpinWait();
                }
            }
        }).isInstanceOf(Cancellation.TimedOut.class);
        assertThat(System.nanoTime() - started).isGreaterThanOrEqualTo(900_000_000L);
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
    }
}
