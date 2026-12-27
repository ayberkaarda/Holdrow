package dev.holdrow.redis;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Redis for those who can do without it. Nobody waits long for an answer, and after some failures nobody asks. */
@Component
public class OptionalRedis {

    private static final Logger LOG = LoggerFactory.getLogger(OptionalRedis.class);

    private final StringRedisTemplate redis;
    private final Counter without;
    private final AtomicBoolean isConnecting = new AtomicBoolean();
    private volatile boolean isConnected;
    private final CircuitBreaker breaker = CircuitBreaker.of(
            "redis",
            CircuitBreakerConfig.custom()
                    .slidingWindowSize(20)
                    .minimumNumberOfCalls(5)
                    .failureRateThreshold(50)
                    // An answer that takes so long saves nobody any time.
                    .slowCallDurationThreshold(Duration.ofMillis(100))
                    .slowCallRateThreshold(50)
                    .waitDurationInOpenState(Duration.ofSeconds(1))
                    .permittedNumberOfCallsInHalfOpenState(2)
                    .build());

    OptionalRedis(StringRedisTemplate redis, MeterRegistry metrics) {
        this.redis = redis;
        this.without = Counter.builder("holdrow.without.redis")
                .description("Questions that Redis did not answer, so the service had to do without")
                .register(metrics);
    }

    /** Empty if there is no answer. Then nobody knows whether Redis has done what it was asked for. */
    public <T> Optional<T> ask(Function<StringRedisTemplate, T> question) {
        // The first connection is made by one caller while all others wait in line, each for a timeout of its own.
        if (!isConnected && !isConnecting.compareAndSet(false, true)) {
            without.increment();
            return Optional.empty();
        }
        try {
            Optional<T> answer = breaker.executeSupplier(() -> Optional.ofNullable(question.apply(redis)));
            isConnected = true;
            return answer;
        } catch (DataAccessException e) {
            LOG.warn("Redis did not answer, going on without it: {}", e.getMessage());
        } catch (CallNotPermittedException e) {
            LOG.debug("Not asking Redis for a moment");
        } finally {
            isConnecting.set(false);
        }
        without.increment();
        return Optional.empty();
    }
}
