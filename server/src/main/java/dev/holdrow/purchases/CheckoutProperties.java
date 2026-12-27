package dev.holdrow.purchases;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * How unfinished purchases are continued.
 *
 * @param interval how often to look for them
 * @param lease when somebody else may go on with a purchase after the program that worked on it has died. Must be longer
 *     than one attempt takes
 * @param parallel how many are worked on at the same time
 * @param firstRetry the wait after the first failure, which doubles each time
 * @param longestRetry the longest wait
 */
@ConfigurationProperties("holdrow.checkout")
record CheckoutProperties(
        Duration interval, Duration lease, int parallel, Duration firstRetry, Duration longestRetry) {}
