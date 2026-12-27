package dev.holdrow.holds;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Asks Redis first, where one short script claims all seats or none. Only who gets through goes on to the database, like
 * with {@link OptimisticHolds}, and only the database decides. If Redis is away, slow or has forgotten everything, more
 * customers get through, and that is all.
 */
@Component
class RedisHolds implements HoldStrategy {

    private static final Logger LOG = LoggerFactory.getLogger(RedisHolds.class);

    /**
     * How long a claim lasts until the database has decided. Longer than a transaction usually takes. If this program
     * dies in between, nobody else gets these seats for so long.
     */
    private static final Duration UNDECIDED = Duration.ofSeconds(10);

    /**
     * Returns the positions of the seats that others have, with commas. Claims of the same customer are no obstacle: the database
     * knows whether this is a repetition.
     */
    private static final RedisScript<String> CLAIM = RedisScript.of("""
            local taken = {}
            for i, key in ipairs(KEYS) do
                local owner = redis.call('get', key)
                if owner and string.sub(owner, 1, #ARGV[1]) ~= ARGV[1] then taken[#taken + 1] = i end
            end
            if #taken == 0 then
                for _, key in ipairs(KEYS) do redis.call('set', key, ARGV[1] .. ARGV[2], 'NX', 'PX', ARGV[3]) end
            end
            return table.concat(taken, ',')
            """, String.class);

    /** For claims that still belong to this attempt: a new end, or no claim any more if the time is 0. */
    private static final RedisScript<Long> SETTLE = RedisScript.of("""
            local mine = 0
            for _, key in ipairs(KEYS) do
                if redis.call('get', key) == ARGV[1] then
                    mine = mine + 1
                    redis.call('pexpire', key, ARGV[2])
                end
            end
            return mine
            """, Long.class);

    private final StringRedisTemplate redis;
    private final OptimisticHolds database;
    private final Counter without;
    private final AtomicBoolean isConnecting = new AtomicBoolean();
    private volatile boolean isConnected;
    private final CircuitBreaker breaker = CircuitBreaker.of(
            "redis",
            CircuitBreakerConfig.custom()
                    .slidingWindowSize(20)
                    .minimumNumberOfCalls(5)
                    .failureRateThreshold(50)
                    .waitDurationInOpenState(Duration.ofSeconds(1))
                    .permittedNumberOfCallsInHalfOpenState(2)
                    .build());

    RedisHolds(StringRedisTemplate redis, OptimisticHolds database, MeterRegistry metrics) {
        this.redis = redis;
        this.database = database;
        this.without = Counter.builder("holdrow.holds.without.redis")
                .description("Questions that Redis did not answer, so the database had to do without")
                .register(metrics);
    }

    @Override
    public Attempt begin(String customer, UUID event, SortedSet<String> seats) {
        // Not the name itself, which is nobody's business in Redis.
        String owner = UUID.nameUUIDFromBytes(customer.getBytes(StandardCharsets.UTF_8)) + ":";
        String attempt = UUID.randomUUID().toString();
        List<String> names = List.copyOf(seats);
        List<String> keys = keys(event, names);
        String positions =
                ask(() -> redis.execute(CLAIM, keys, owner, attempt, String.valueOf(UNDECIDED.toMillis())), "");
        SortedSet<String> taken = new TreeSet<>();
        if (positions != null && !positions.isEmpty()) {
            for (String position : positions.split(",", -1)) {
                taken.add(names.get(Integer.parseInt(position) - 1));
            }
        }
        if (!taken.isEmpty()) {
            return new Claimed(keys, owner + attempt, taken, claim -> taken);
        }
        try {
            Attempt next = database.begin(customer, event, seats);
            return new Claimed(keys, owner + attempt, next.taken(), next);
        } catch (RuntimeException e) {
            settle(keys, owner + attempt, Duration.ZERO);
            throw e;
        }
    }

    /** Without this others would have to wait until the hold would have ended. */
    @Override
    public void givenBack(UUID event, Collection<String> seats) {
        ask(() -> redis.delete(keys(event, List.copyOf(seats))), 0L);
    }

    private void settle(List<String> keys, String claim, Duration left) {
        ask(() -> redis.execute(SETTLE, keys, claim, String.valueOf(Math.max(0, left.toMillis()))), 0L);
    }

    private <T> T ask(Supplier<T> question, T otherwise) {
        // The first connection is made by one caller while all others wait in line, each for a timeout of its own.
        if (!isConnected && !isConnecting.compareAndSet(false, true)) {
            without.increment();
            return otherwise;
        }
        try {
            T answer = breaker.executeSupplier(question);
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
        return otherwise;
    }

    /** The braces keep all seats of an event on one node of a cluster, because one script needs them together. */
    private static List<String> keys(UUID event, List<String> seats) {
        return seats.stream().map(seat -> "seat:{" + event + "}:" + seat).toList();
    }

    private final class Claimed implements Attempt {

        private final List<String> keys;
        private final String claim;
        private final SortedSet<String> taken;
        private final Attempt next;

        Claimed(List<String> keys, String claim, SortedSet<String> taken, Attempt next) {
            this.keys = keys;
            this.claim = claim;
            this.taken = taken;
            this.next = next;
        }

        @Override
        public SortedSet<String> taken() {
            return taken;
        }

        @Override
        public SortedSet<String> take(Claim seats) {
            return next.take(seats);
        }

        @Override
        public void succeeded(Duration left) {
            settle(keys, claim, left);
        }

        @Override
        public void failed() {
            settle(keys, claim, Duration.ZERO);
        }
    }
}
