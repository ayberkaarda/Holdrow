package dev.holdrow.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.holdrow.domain.Admission.Step;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

class AdmissionTest {

    private static final Instant OPEN = Instant.parse("2027-01-01T18:00:00Z");

    /** With pauses of any length and a line that is sometimes empty, never more than the pace allows. */
    @Property
    void neverFasterThanThePace(
            @ForAll @IntRange(min = 1, max = 6_000) int perMinute,
            @ForAll @Size(max = 60) List<@IntRange(max = 5_000) Integer> pauses,
            @ForAll @IntRange(max = 50) int waiting) {
        Admission admission = new Admission(perMinute);
        Instant now = OPEN;
        Instant nextAt = OPEN;
        long admitted = 0;
        for (int pause : pauses) {
            now = now.plusMillis(pause);
            Step step = admission.at(now, nextAt, waiting);
            assertThat(step.people()).isBetween(0, waiting);
            assertThat(step.nextAt()).isAfterOrEqualTo(nextAt);
            admitted += step.people();
            nextAt = step.nextAt();
            assertThat(admission.at(now, nextAt, 0).people()).isZero();
        }
        double minutes = Duration.between(OPEN, now).toMillis() / 60_000.0;
        assertThat((double) admitted).isLessThanOrEqualTo(minutes * perMinute + 1.001);
    }

    /** A line that never ends moves exactly at the pace if somebody looks often enough. */
    @Property
    void nothingIsLostWhileSomebodyLooks(@ForAll @IntRange(min = 1, max = 6_000) int perMinute) {
        Admission admission = new Admission(perMinute);
        Instant nextAt = OPEN;
        long admitted = 0;
        for (int second = 0; second <= 120; second++) {
            Step step = admission.at(OPEN.plusSeconds(second), nextAt, Integer.MAX_VALUE);
            admitted += step.people();
            nextAt = step.nextAt();
        }
        assertThat(admitted).isBetween(2L * perMinute, 2L * perMinute + 2);
    }
}
