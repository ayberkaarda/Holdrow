package dev.holdrow.domain;

import static org.assertj.core.api.Assertions.assertThat;

import dev.holdrow.domain.PurchaseState.Consequence;
import java.time.Duration;
import java.util.List;
import java.util.Random;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.constraints.IntRange;
import net.jqwik.api.constraints.Size;

class PurchaseStateTest {

    /** Answers in any order, twice or never: money and tickets always fit when the purchase has come to an end. */
    @Property
    void moneyIsNeverKeptWithoutTickets(
            @ForAll @Size(max = 12) List<PaymentStatus> answers, @ForAll boolean seatsAreThere, @ForAll boolean late) {
        PurchaseState state = late ? PurchaseState.CANCELLING : PurchaseState.PAYING;
        boolean tookMoney = false;
        boolean hasTickets = false;
        for (PaymentStatus answer : answers) {
            tookMoney |= answer == PaymentStatus.SUCCEEDED;
            switch (state.after(answer)) {
                case NOTHING -> {}
                case SELL_OR_REFUND -> {
                    hasTickets = seatsAreThere;
                    state = seatsAreThere ? PurchaseState.CONFIRMED : PurchaseState.REFUNDING;
                }
                case FAIL -> state = PurchaseState.FAILED;
                case REFUND -> state = PurchaseState.REFUNDING;
                case CLOSE -> state = PurchaseState.REFUNDED;
            }
            assertThat(hasTickets).isEqualTo(state == PurchaseState.CONFIRMED);
            if (state == PurchaseState.REFUNDED) {
                assertThat(answers).contains(PaymentStatus.REFUNDED);
            }
            if (state == PurchaseState.FAILED) {
                assertThat(tookMoney).isFalse();
            }
        }
        // As long as nobody knows the answer, somebody has to ask.
        if (!tookMoney && answers.stream().allMatch(answer -> answer == PaymentStatus.PENDING)) {
            assertThat(state.isUnfinished()).isTrue();
        }
    }

    @Property
    void anAnswerThatComesAgainChangesNothing(@ForAll PurchaseState state, @ForAll PaymentStatus answer) {
        PurchaseState next = switch (state.after(answer)) {
            case NOTHING -> state;
            case SELL_OR_REFUND -> PurchaseState.CONFIRMED;
            case FAIL -> PurchaseState.FAILED;
            case REFUND -> PurchaseState.REFUNDING;
            case CLOSE -> PurchaseState.REFUNDED;
        };
        assertThat(next.after(answer)).isEqualTo(Consequence.NOTHING);
    }

    @Property
    void waitsGrowUpToALimit(@ForAll @IntRange(min = 1, max = 1_000) int attempts, @ForAll long seed) {
        Backoff backoff = new Backoff(Duration.ofMillis(200), Duration.ofSeconds(30));
        long full = attempts > 8 ? 30_000 : Math.min(200L << (attempts - 1), 30_000);
        assertThat(backoff.after(attempts, new Random(seed)).toMillis()).isBetween(full / 2, full);
    }
}
