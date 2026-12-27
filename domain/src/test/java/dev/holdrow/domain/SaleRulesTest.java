package dev.holdrow.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import dev.holdrow.domain.SaleWindow.State;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class SaleRulesTest {

    private static final Instant OPENS = Instant.parse("2027-01-10T09:00:00Z");
    private static final Instant CLOSES = Instant.parse("2027-03-13T17:00:00Z");

    @Test
    void theFirstMomentBelongsToTheSaleAndTheLastDoesNot() {
        SaleWindow sale = new SaleWindow(OPENS, CLOSES);
        assertThat(sale.at(OPENS.minusNanos(1))).isEqualTo(State.NOT_YET_OPEN);
        assertThat(sale.at(OPENS)).isEqualTo(State.OPEN);
        assertThat(sale.at(CLOSES.minusNanos(1))).isEqualTo(State.OPEN);
        assertThat(sale.at(CLOSES)).isEqualTo(State.CLOSED);
        assertThatIllegalArgumentException().isThrownBy(() -> new SaleWindow(OPENS, OPENS));
    }

    @Test
    void aSelectionIsSortedAndNamesEachSeatOnce() {
        SeatSelection selection = SeatSelection.of(List.of("G14", "G12", "G14", "G13"));
        assertThat(selection.seats()).containsExactly("G12", "G13", "G14");
        assertThat(selection.isWithin(3)).isTrue();
        assertThat(selection.isWithin(2)).isFalse();
        assertThat(selection).isEqualTo(SeatSelection.of(List.of("G12", "G13", "G14")));
        assertThatIllegalArgumentException().isThrownBy(() -> SeatSelection.of(List.of()));
    }
}
