package dev.holdrow.line;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Waiting rooms.
 *
 * @param secret signs the passes. All instances need the same
 * @param passLifetime how long somebody has to choose seats after going in
 * @param interval how often people go in
 */
@ConfigurationProperties("holdrow.line")
record LineProperties(String secret, Duration passLifetime, Duration interval) {

    private static final int SHORTEST_SECRET = 32;

    LineProperties {
        if (secret == null || secret.length() < SHORTEST_SECRET) {
            throw new IllegalArgumentException("The secret for passes needs at least 32 characters");
        }
    }

    @Override
    public String toString() {
        return "LineProperties[" + passLifetime + ", " + interval + "]";
    }
}
