package com.tririvenord.preference;

import com.tririvenord.common.LanguageCode;
import com.tririvenord.common.Sector;
import com.tririvenord.municipality.Municipality;
import com.tririvenord.municipality.MunicipalityService;
import com.tririvenord.preference.dto.UserPreferenceRequest;
import com.tririvenord.preference.dto.UserPreferenceResponse;
import org.springframework.stereotype.Service;

@Service
public class UserPreferenceService {
    private final UserPreferenceMapper mapper;
    private final MunicipalityService municipalities;

    public UserPreferenceService(UserPreferenceMapper mapper, MunicipalityService municipalities) {
        this.mapper = mapper;
        this.municipalities = municipalities;
    }

    public UserPreference getForUser(Long userId) {
        return mapper.findByUserId(userId)
                .orElseGet(() -> {
                    insertDefaultFor(userId);
                    return mapper.findByUserId(userId).orElseThrow();
                });
    }

    /**
     * The row a new account starts with: the default city and a sector that
     * city actually has.
     *
     * <p>Both used to be constants -- no city at all, and the literal
     * 'north'. With four cities the first violates NOT NULL and the second
     * names a place three of them do not have.
     */
    public void insertDefaultFor(Long userId) {
        insertFor(userId, null, null, null, null, null);
    }

    /**
     * The row a new account starts with, from what the resident had already
     * chosen before signing up. Anything null falls back to the default; a
     * town or sector that does not exist is refused, as in {@link #update}.
     */
    public void insertFor(Long userId, String townSlug, Sector sector, Boolean sectorAssumed,
                          LanguageCode language, Boolean reminders) {
        Municipality city = townSlug == null || townSlug.isBlank()
                ? municipalities.defaultMunicipality()
                : municipalities.requireBySlug(townSlug);
        // A sector means nothing without the town it belongs to.
        Sector chosen = townSlug == null || townSlug.isBlank() ? null : sector;
        if (chosen != null) {
            municipalities.requireSector(city, chosen);
        }
        // The default sector is a guess unless the town has only one to give.
        boolean assumed = chosen == null
                ? hasSeveralSpecificSectors(city)
                : Boolean.TRUE.equals(sectorAssumed);
        mapper.insert(userId, city.id(),
                chosen == null ? municipalities.defaultSectorOf(city) : chosen,
                assumed,
                language == null ? LanguageCode.fr : language,
                reminders == null || reminders);
    }

    public UserPreferenceResponse describe(UserPreference preference) {
        return new UserPreferenceResponse(
                municipalities.requireById(preference.municipalityId()).slug(),
                preference.sector(), preference.sectorAssumed(), preference.languageCode(), preference.reminderEnabled());
    }

    public UserPreference update(Long userId, UserPreferenceRequest request) {
        Municipality city = municipalities.requireBySlug(request.municipality());
        // Rejected here rather than stored and failing later: a sector the
        // city does not have is not a preference, it is a 404.
        municipalities.requireSector(city, request.sector());
        mapper.update(userId, city.id(), request.sector(), Boolean.TRUE.equals(request.sectorAssumed()),
                request.languageCode(), request.reminderEnabled());
        return mapper.findByUserId(userId).orElseThrow();
    }

    private boolean hasSeveralSpecificSectors(Municipality city) {
        return municipalities.sectorsOf(city).stream()
                .filter(s -> !Sector.ALL.code().equals(s.code()))
                .count() > 1;
    }
}
