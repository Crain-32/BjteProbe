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
}
