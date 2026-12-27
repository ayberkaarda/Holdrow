package dev.holdrow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.TaskScheduler;

@IntegrationTest
class JobsTest {

    @Autowired
    TaskScheduler scheduler;

    /** For example the one that publishes, while Kafka does not answer. */
    @Test
    void aJobThatHangsDoesNotStopTheOthers() throws Exception {
        CountDownLatch hanging = new CountDownLatch(3);
        CountDownLatch end = new CountDownLatch(1);
        CountDownLatch others = new CountDownLatch(3);
        Runnable hang = () -> {
            hanging.countDown();
            try {
                end.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        };
        var jobs = Stream.of(hang, hang, hang, (Runnable) others::countDown)
                .map(job -> scheduler.scheduleWithFixedDelay(job, Duration.ofMillis(10)))
                .toList();
        try {
            assertThat(hanging.await(5, TimeUnit.SECONDS)).isTrue();
            assertThat(others.await(5, TimeUnit.SECONDS)).isTrue();
        } finally {
            end.countDown();
            jobs.forEach(job -> job.cancel(true));
        }
    }
}
