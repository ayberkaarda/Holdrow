package dev.holdrow.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.holdrow.domain.RateLimit.Decision;
import java.util.ArrayList;
import java.util.List;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

class RateLimitTest {

    /** Whatever the pattern, in no period are there more than the pace allows plus what is allowed at once. */
    @Property
    void noPeriodHasTooMany(
            @ForAll @IntRange(min = 1, max = 100) int perSecond,
            @ForAll @IntRange(min = 1, max = 20) int atOnce,
            @ForAll @Size(max = 80) List<@IntRange(max = 200_000) Integer> pauses) {
        RateLimit limit = new RateLimit(perSecond, atOnce);
        long now = 1_000_000_000L;
        long doneAt = 0;
        List<Long> allowed = new ArrayList<>();
        for (int pause : pauses) {
            now += pause;
            Decision decision = limit.decide(doneAt, now);
            doneAt = decision.doneAt();
            if (decision.isAllowed()) {
                allowed.add(now);
            } else {
                assertThat(limit.decide(doneAt, now + decision.waitMicros() - 1).isAllowed())
                        .isFalse();
                assertThat(limit.decide(doneAt, now + decision.waitMicros()).isAllowed())
                        .isTrue();
            }
        }
        for (int from = 0; from < allowed.size(); from++) {
            for (int to = from; to < allowed.size(); to++) {
                long period = allowed.get(to) - allowed.get(from);
                assertThat(to - from + 1L).isLessThanOrEqualTo(atOnce + period / limit.paceMicros());
            }
        }
    }

    @Property
    void afterARestAllAreAllowedAtOnce(
            @ForAll @IntRange(min = 1, max = 1_000) int perSecond, @ForAll @IntRange(min = 1, max = 50) int atOnce) {
        RateLimit limit = new RateLimit(perSecond, atOnce);
        long doneAt = 0;
        for (int i = 0; i < atOnce; i++) {
            Decision decision = limit.decide(doneAt, 5_000_000);
            assertThat(decision.isAllowed()).isTrue();
            doneAt = decision.doneAt();
        }
        assertThat(limit.decide(doneAt, 5_000_000).isAllowed()).isFalse();
    }
}
