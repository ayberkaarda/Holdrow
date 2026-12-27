package dev.holdrow;

import java.time.Duration;
import org.springframework.boot.task.ThreadPoolTaskSchedulerBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/**
 * Threads for what runs again and again. With virtual threads Spring would run all such jobs on a single one, and while
 * Kafka does not answer nobody would get in from the waiting rooms.
 */
@Configuration(proxyBeanMethods = false)
class JobConfiguration {

    /** More than there are jobs. */
    private static final int THREADS = 8;

    @Bean
    ThreadPoolTaskScheduler taskScheduler(ThreadPoolTaskSchedulerBuilder builder) {
        return builder.poolSize(THREADS)
                .threadNamePrefix("job-")
                // Before the database connections are closed. Sending to Kafka takes the longest, and gives up earlier.
                .awaitTermination(true)
                .awaitTerminationPeriod(Duration.ofSeconds(10))
                .build();
    }
}
