package com.tririvenord.collection;

import com.tririvenord.common.LocalClock;
import com.tririvenord.collection.dto.CollectionHolidayRequest;
import com.tririvenord.config.CacheConfig;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Administering the days the city does not collect.
 *
 * <p>The part worth reading is {@link #rebuild}. Writing the
 * row is not enough: {@link CollectionCalendarTopUp} only ever generates
 * <em>after</em> each rule's high-water mark, so a holiday added for next
 * month would be recorded and then ignored, because the collection it is
 * supposed to move was materialized weeks ago. An administrator would see
 * their change saved and the calendar unchanged, which is worse than having no
 * screen at all.
 */
@Service
public class CollectionHolidayService {
    private final CollectionHolidayMapper holidays;
    private final CollectionEventMapper events;
    private final CollectionScheduleRuleMapper rules;
    private final CollectionCalendarTopUp topUp;
    private final CacheManager cacheManager;
    private final Clock clock;

    @Autowired
    public CollectionHolidayService(
            CollectionHolidayMapper holidays,
            CollectionEventMapper events,
            CollectionScheduleRuleMapper rules,
            CollectionCalendarTopUp topUp,
            CacheManager cacheManager
    ) {
        this(holidays, events, rules, topUp, cacheManager, LocalClock.system());
    }

    /** The clock is injectable so a test can rebuild the calendar at a date it chooses. */
    public CollectionHolidayService(
            CollectionHolidayMapper holidays,
            CollectionEventMapper events,
            CollectionScheduleRuleMapper rules,
            CollectionCalendarTopUp topUp,
            CacheManager cacheManager,
            Clock clock
    ) {
        this.holidays = holidays;
        this.events = events;
        this.rules = rules;
        this.topUp = topUp;
        this.cacheManager = cacheManager;
        this.clock = clock;
    }

    public List<CollectionHoliday> list(long municipalityId) {
        return holidays.findAll(municipalityId);
    }

    @Transactional
    public CollectionHoliday create(long municipalityId, CollectionHolidayRequest request) {
        List<CollectionHoliday> before = holidays.findAll(municipalityId);
        holidays.insert(from(municipalityId, null, request));
        rebuild(municipalityId, request.holidayDate(), before);
        CollectionHoliday saved = holidays.findByDateAndSector(
                municipalityId, request.holidayDate(), request.sector());
        if (saved == null) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Holiday was not stored");
        }
        return saved;
    }

    @Transactional
    public CollectionHoliday update(Long id, CollectionHolidayRequest request) {
        CollectionHoliday existing = require(id);
        // The city comes from the stored row, not the request: moving a
        // holiday between cities is not an edit, it is two edits.
        long municipalityId = existing.municipalityId();
        List<CollectionHoliday> before = holidays.findAll(municipalityId);
        if (holidays.update(from(municipalityId, id, request)) == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Holiday not found");
        }
        // Moving a holiday invalidates both days: the one it no longer closes
        // and the one it now does. Rebuilding from the earlier covers both.
        rebuild(municipalityId, earlier(existing.holidayDate(), request.holidayDate()), before);
        return require(id);
    }

    /** One holiday, or 404. Admin writes need its city before changing it. */
    public CollectionHoliday get(Long id) {
        return require(id);
    }

    @Transactional
    public void delete(Long id) {
        CollectionHoliday existing = require(id);
        List<CollectionHoliday> before = holidays.findAll(existing.municipalityId());
        holidays.delete(id);
        // The collection it was moving has to come back to its ordinary day.
        rebuild(existing.municipalityId(), existing.holidayDate(), before);
    }

    /**
     * Regenerates the calendar around {@code date} so a holiday change is
     * actually reflected in it.
     *
     * <p>Not simply from {@code date} onward. A shift can be negative -
     * Christmas on a Friday is collected on Thursday the 24th in three of the
     * four towns - so the event a holiday moved can sit before the holiday
     * itself. Starting at the 25th left that event in place and generated a
     * second one beside it. {@link #cleanStart} finds where to start instead.
     *
     * <p>Two bounds keep this honest. It deletes only generated occurrences,
     * so an administrator's own hand-entered collection is not collateral
     * damage - that is what {@code auto_generated} is for, and editing a generated
     * collection makes it the administrator's own. And it
     * never reaches before today: the past is not rebuilt, because nothing
     * reads it and changing it would be rewriting history.
     *
     * <p>It does override one rule deliberately: an occurrence an
     * administrator deleted inside the rebuilt window comes back. That is the
     * trade, and this is the right side of it - the administrator is asking
     * for the calendar to change, and a stale collection on a day the city is
     * closed is the exact error this table exists to prevent.
     */
    private void rebuild(long municipalityId, LocalDate date, List<CollectionHoliday> before) {
        // The holidays as they were decide where today's events sit; the
        // holidays as they are now decide where the new ones will.
        List<CollectionHoliday> beforeAndAfter = new ArrayList<>(before);
        beforeAndAfter.addAll(holidays.findAll(municipalityId));

        LocalDate today = LocalDate.now(clock);
        LocalDate start = cleanStart(date, beforeAndAfter);
        // Events before today are not deleted. But the clean start can be
        // before today - yesterday's collection moved to today - and then the
        // regeneration still has to begin there, or deleting today's events
        // drops that collection for good.
        LocalDate from = start.isBefore(today) ? today : start;

        // Scoped to the city whose holiday changed. Rewinding every city's
        // rules would regenerate three calendars nobody asked about, and the
        // generated_through marks are what make the top-up cheap.
        events.deleteGeneratedFrom(municipalityId, from);
        rules.rewindGeneratedThrough(municipalityId, start.minusDays(1));
        topUp.topUp(start);

        // topUp only clears the cache when it wrote something. A rebuild that
        // removes an occurrence and generates nothing in its place still
        // changed what residents should see.
        Optional.ofNullable(cacheManager.getCache(CacheConfig.UPCOMING_COLLECTIONS)).ifPresent(Cache::clear);
    }

    /**
     * The latest day, no later than {@code date}, that no holiday moves a
     * collection across.
     *
     * <p>Events are deleted by the day they landed on and regenerated by the
     * day they were scheduled for. Those two only describe the same set of
     * collections if nothing scheduled before the start landed after it, or
     * the reverse; otherwise one is duplicated or lost.
     */
    static LocalDate cleanStart(LocalDate date, List<CollectionHoliday> holidays) {
        LocalDate start = date;
        while (movesAcross(start, holidays)) {
            start = start.minusDays(1);
        }
        return start;
    }

    private static boolean movesAcross(LocalDate start, List<CollectionHoliday> holidays) {
        return holidays.stream().anyMatch(holiday -> {
            LocalDate scheduled = holiday.holidayDate();
            LocalDate landed = scheduled.plusDays(holiday.shiftDays());
            return scheduled.isBefore(start) != landed.isBefore(start);
        });
    }

    private CollectionHoliday require(Long id) {
        CollectionHoliday holiday = holidays.findById(id);
        if (holiday == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Holiday not found");
        }
        return holiday;
    }

    private static LocalDate earlier(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }

    private static CollectionHoliday from(long municipalityId, Long id, CollectionHolidayRequest request) {
        return new CollectionHoliday(id, municipalityId, request.holidayDate(), request.nameFr(), request.nameEn(),
                request.nameZh(), request.shiftDays(), request.sector(), request.sourceUrl(), request.active());
    }
}
