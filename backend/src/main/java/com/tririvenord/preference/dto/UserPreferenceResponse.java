package com.tririvenord.preference.dto;

import com.tririvenord.common.LanguageCode;
import com.tririvenord.common.Sector;

/**
 * An account's settings, in the same terms the client sends them.
 *
 * <p>The town goes out as its slug, beside the sector, because a sector means
 * nothing without it. The response used to carry an internal
 * {@code municipalityId} the client could not use, so it applied Blainville's
 * "south" to whichever town was on screen.
 */
public record UserPreferenceResponse(
        String municipality,
        Sector sector,
        boolean sectorAssumed,
        LanguageCode languageCode,
        boolean reminderEnabled
) {
}
