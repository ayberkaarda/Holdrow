package dev.holdrow.limits;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import dev.holdrow.domain.RateLimit;
import dev.holdrow.domain.RateLimit.Decision;
import dev.holdrow.redis.OptionalRedis;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

/**
 * Counts the requests of each client over all instances of the service in Redis (docs/adr/0006). Without Redis each
 * instance counts for itself.
 */
@Component
public class RateLimits {

    /** The same as {@link RateLimit#decide}, with the clock of Redis. Returns how long to wait in microseconds. */
    private static final RedisScript<Long> DECIDE = RedisScript.of("""
            local time = redis.call('time')
            local now = time[1] * 1000000 + time[2]
            local pace = tonumber(ARGV[1])
            local next = math.max(tonumber(redis.call('get', KEYS[1]) or 0), now) + pace
            local wait = next - now - ARGV[2] * pace
            if wait > 0 then return wait end
            redis.call('set', KEYS[1], string.format('%.0f', next), 'PX', math.ceil((next - now) / 1000))
            return 0
            """, Long.class);

    private final OptionalRedis redis;
    private final LimitProperties limits;
    private final Cache<String, Long> local = Caffeine.newBuilder()
            .maximumSize(100_000)
            .expireAfterAccess(Duration.ofMinutes(5))
            .build();

    RateLimits(OptionalRedis redis, LimitProperties limits) {
        this.redis = redis;
        this.limits = limits;
    }

    /** Returns how long to wait, or zero if the request is allowed. */
    public Duration customer(String name) {
        return check(
                "rate:customer:" + UUID.nameUUIDFromBytes(name.getBytes(StandardCharsets.UTF_8)), limits.customer());
    }

    /** Returns how long to wait, or zero if the request is allowed. */
    public Duration address(String address) {
        return check("rate:address:" + network(address), limits.address());
    }

    private Duration check(String key, RateLimit limit) {
        long micros = redis.ask(template -> template.execute(
                        DECIDE, List.of(key), String.valueOf(limit.paceMicros()), String.valueOf(limit.atOnce())))
                .orElseGet(() -> alone(key, limit));
        return Duration.ofNanos(micros * 1_000);
    }

    private long alone(String key, RateLimit limit) {
        long[] wait = new long[1];
        local.asMap().compute(key, (_, doneAt) -> {
            // Not before: with many requests from one address the turn can come long after the question.
            long now = System.nanoTime() / 1_000;
            Decision decision = limit.decide(doneAt == null ? now : doneAt, now);
            wait[0] = decision.waitMicros();
            return decision.doneAt();
        });
        return wait[0];
    }

    /** With IPv6 one customer has a whole network of 2^64 addresses. */
    static String network(String address) {
        InetAddress parsed;
        try {
            parsed = InetAddress.ofLiteral(address);
        } catch (IllegalArgumentException e) {
            return "unknown";
        }
        return parsed instanceof Inet6Address
                ? HexFormat.of().formatHex(Arrays.copyOf(parsed.getAddress(), 8))
                : parsed.getHostAddress();
    }
}
