package dev.holdrow.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

@Timeout(30)
class SharedReadsTest {

    /** The world changes all the time, and no answer may be from before its question. */
    @Test
    void manyShareAFewReadingsAndNoAnswerIsOlderThanItsQuestion() throws Exception {
        AtomicInteger world = new AtomicInteger();
        AtomicInteger readings = new AtomicInteger();
        AtomicInteger atOnce = new AtomicInteger();
        AtomicInteger most = new AtomicInteger();
        SharedReads<String, Integer> reads = new SharedReads<>(key -> {
            readings.incrementAndGet();
            most.accumulateAndGet(atOnce.incrementAndGet(), Math::max);
            int seen = world.get();
            pause(2);
            atOnce.decrementAndGet();
            return seen;
        });
        List<Future<Boolean>> all = new ArrayList<>();
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 200; i++) {
                all.add(threads.submit(() -> {
                    boolean isFresh = true;
                    for (int j = 0; j < 50; j++) {
                        int before = world.incrementAndGet();
                        isFresh &= reads.get("hall") >= before;
                    }
                    return isFresh;
                }));
            }
            for (Future<Boolean> one : all) {
                assertThat(one.get()).isTrue();
            }
        }
        assertThat(readings.get()).isLessThan(2_000);
        assertThat(most.get()).isLessThanOrEqualTo(2);
    }

    @Test
    void aFailureIsForThoseWhoAskedAndNotForTheNext() {
        AtomicInteger calls = new AtomicInteger();
        SharedReads<String, Integer> reads = new SharedReads<>(key -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("no answer");
            }
            return 7;
        });
        assertThatThrownBy(() -> reads.get("hall"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessage("no answer");
        assertThat(reads.get("hall")).isEqualTo(7);
    }

    private static void pause(int millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
