package com.tririvenord.collection;

import com.tririvenord.collection.dto.CollectionHolidayRequest;
import com.tririvenord.common.Sector;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * What a holiday change asks of the calendar when the clean start is before
 * today: delete only from today, but regenerate from the clean start.
 *
 * <p>Clamping both to today deleted the collection Monday's holiday had moved
 * to Tuesday and never generated it again, because it was scheduled on Monday.
 */
class CollectionHolidayRebuildTest {
    private static final long MUNI = 1L;
    private static final ZoneId ZONE = ZoneId.of("America/Toronto");
    private static final LocalDate MONDAY = LocalDate.parse("2026-11-02");
    private static final LocalDate TUESDAY = MONDAY.plusDays(1);

    @Test
    void aChangeOnTheDayAMovedCollectionLandsRegeneratesItFromItsScheduledDay() {
        CollectionHolidayMapper holidays = mock(CollectionHolidayMapper.class);
        CollectionEventMapper events = mock(CollectionEventMapper.class);
        CollectionScheduleRuleMapper rules = mock(CollectionScheduleRuleMapper.class);
        CollectionCalendarTopUp topUp = mock(CollectionCalendarTopUp.class);
        CollectionHoliday mondays = new CollectionHoliday(1L, MUNI, MONDAY, "f", "e", "z", 1, Sector.ALL, null, true);
        CollectionHoliday tuesdays = new CollectionHoliday(2L, MUNI, TUESDAY, "f", "e", "z", 1, Sector.ALL, null, true);
        when(holidays.findAll(MUNI)).thenReturn(List.of(mondays), List.of(mondays, tuesdays));
        when(holidays.findByDateAndSector(anyLong(), any(), any())).thenReturn(tuesdays);
        Clock clock = Clock.fixed(ZonedDateTime.of(TUESDAY.atTime(10, 0), ZONE).toInstant(), ZONE);

        new CollectionHolidayService(holidays, events, rules, topUp, mock(CacheManager.class), clock)
                .create(MUNI, new CollectionHolidayRequest(TUESDAY, "f", "e", "z", 1, Sector.ALL, null, true));

        verify(events).deleteGeneratedFrom(MUNI, TUESDAY);
        verify(rules).rewindGeneratedThrough(eq(MUNI), eq(MONDAY.minusDays(1)));
        verify(topUp).topUp(MONDAY);
    }
}
