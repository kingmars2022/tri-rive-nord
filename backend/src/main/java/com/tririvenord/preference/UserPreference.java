package com.tririvenord.preference;

import com.tririvenord.common.LanguageCode;
import com.tririvenord.common.Sector;


public record UserPreference(
        Long userId,
        Long municipalityId,
        Sector sector,
        boolean sectorAssumed,
        LanguageCode languageCode,
        boolean reminderEnabled
) {
}
