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
 * with {@link OptimisticHolds}, and only the database gives seats away.
 *
 * <p>Redis is never believed for longer than {@link #BELIEVED}. If it is away or has forgotten everything, more customers
 * get through. If it did not hear that a seat is free again, that seat is refused for this short time.
 */
@Component
class RedisHolds implements HoldStrategy {

    private static final Logger LOG = LoggerFactory.getLogger(RedisHolds.class);

    /**
     * How long a claim lasts, whether it led to a hold or found that somebody has the seat. After that the next customer
     * looks into the database again. So for each seat that many people want, there is one look in this time.
     */
    private static final Duration BELIEVED = Duration.ofSeconds(3);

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

    /** Removes claims that still belong to this attempt. */
    private static final RedisScript<Long> GIVE_BACK = RedisScript.of("""
            local mine = 0
            for _, key in ipairs(KEYS) do
                if redis.call('get', key) == ARGV[1] then mine = mine + redis.call('del', key) end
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
                    // An answer that takes so long saves nobody any time.
                    .slowCallDurationThreshold(Duration.ofMillis(100))
                    .slowCallRateThreshold(50)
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
                ask(() -> redis.execute(CLAIM, keys, owner, attempt, String.valueOf(BELIEVED.toMillis())), "");
        SortedSet<String> taken = new TreeSet<>();
        if (positions != null && !positions.isEmpty()) {
            for (String position : positions.split(",", -1)) {
                taken.add(names.get(Integer.parseInt(position) - 1));
            }
        }
        if (!taken.isEmpty()) {
            return new Refused(taken);
        }
        try {
            return new Claimed(event, owner + attempt, database.begin(customer, event, seats), seats);
        } catch (RuntimeException e) {
            giveBack(event, names, owner + attempt);
            throw e;
        }
    }

    /** If Redis does not hear this, others have to wait until the claim is over. */
    @Override
    public void givenBack(UUID event, Collection<String> seats) {
        ask(() -> redis.delete(keys(event, List.copyOf(seats))), 0L);
    }

    private void giveBack(UUID event, List<String> seats, String claim) {
        ask(() -> redis.execute(GIVE_BACK, keys(event, seats), claim), 0L);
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

    /** Refused by Redis alone. Nothing was claimed. */
    private record Refused(SortedSet<String> taken) implements Attempt {
        @Override
        public SortedSet<String> take(Claim claim) {
            return taken;
        }
    }

    private final class Claimed implements Attempt {

        private final UUID event;
        private final String claim;
        private final Attempt next;
        private final SortedSet<String> free;

        Claimed(UUID event, String claim, Attempt next, SortedSet<String> seats) {
            this.event = event;
            this.claim = claim;
            this.next = next;
            this.free = new TreeSet<>(seats);
            free.removeAll(next.taken());
        }

        @Override
        public SortedSet<String> taken() {
            return next.taken();
        }

        @Override
        public SortedSet<String> take(Claim wanted) {
            SortedSet<String> taken = next.take(wanted);
            free.removeAll(taken);
            return taken;
        }

        /** The claims on seats that others have stay, and tell the next customers. */
        @Override
        public void failed() {
            if (!free.isEmpty()) {
                giveBack(event, List.copyOf(free), claim);
            }
        }
    }
}
