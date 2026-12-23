package com.tririvenord.collection;

import com.tririvenord.common.Sector;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** Where rebuilding the calendar has to start so that no collection is doubled or lost. */
class CollectionHolidayRebuildStartTest {
    private static final LocalDate CHRISTMAS = LocalDate.parse("2026-12-25");

    private static CollectionHoliday holiday(LocalDate date, int shiftDays) {
        return new CollectionHoliday(1L, 1L, date, "f", "e", "z", shiftDays, Sector.ALL, null, true);
    }

    private static LocalDate startFor(LocalDate date, CollectionHoliday... holidays) {
        return CollectionHolidayService.cleanStart(date, List.of(holidays));
    }

    @Test
    void theHolidaysOwnDateWhenItMovesCollectionsLaterOrThereIsNone() {
        assertThat(startFor(CHRISTMAS)).isEqualTo(CHRISTMAS);
        assertThat(startFor(CHRISTMAS, holiday(CHRISTMAS, 1))).isEqualTo(CHRISTMAS);
    }

    @Test
    void theDayTheCollectionMovedToWhenThatIsEarlier() {
        assertThat(startFor(CHRISTMAS, holiday(CHRISTMAS, -1))).isEqualTo(CHRISTMAS.minusDays(1));
        assertThat(startFor(CHRISTMAS, holiday(CHRISTMAS, -3), holiday(CHRISTMAS, 1)))
                .isEqualTo(CHRISTMAS.minusDays(3));
    }

    @Test
    void theEndOfAChainOfHolidays() {
        assertThat(startFor(CHRISTMAS, holiday(CHRISTMAS, -1), holiday(CHRISTMAS.minusDays(1), -1)))
                .isEqualTo(CHRISTMAS.minusDays(2));
        // The 24th is collected on the 25th, so starting at the 25th would
        // delete that collection without generating it again.
        assertThat(startFor(CHRISTMAS, holiday(CHRISTMAS.minusDays(1), 1)))
                .isEqualTo(CHRISTMAS.minusDays(1));
    }

    @Test
    void holidaysElsewhereInTheYearDoNotMoveIt() {
        assertThat(startFor(CHRISTMAS, holiday(LocalDate.parse("2026-06-24"), 1),
                holiday(LocalDate.parse("2027-01-01"), -1))).isEqualTo(CHRISTMAS);
    }
}
