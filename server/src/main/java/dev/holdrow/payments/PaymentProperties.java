package dev.holdrow.payments;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * The payment provider.
 *
 * @param url where it is
 * @param secret what it signs its callbacks with
 * @param timeout how long to wait for an answer. After that nobody knows what happened, which is an ordinary case
 */
@ConfigurationProperties("holdrow.payments")
record PaymentProperties(URI url, String secret, Duration timeout) {

    private static final int SHORTEST_SECRET = 32;

    PaymentProperties {
        if (secret == null || secret.length() < SHORTEST_SECRET) {
            throw new IllegalArgumentException("The secret of the payment provider needs at least 32 characters");
        }
    }

    @Override
    public String toString() {
        return "PaymentProperties[" + url + "]";
    }
}
