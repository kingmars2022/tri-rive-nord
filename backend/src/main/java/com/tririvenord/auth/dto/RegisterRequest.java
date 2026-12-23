package com.tririvenord.auth.dto;

import com.tririvenord.common.LanguageCode;
import com.tririvenord.common.Sector;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * A new account, and the settings the resident had already chosen.
 *
 * <p>The settings are optional: whatever is missing starts from the default.
 * Without them every account started on Blainville, and a Rosemere resident
 * was sent Blainville's notices.
 */
public record RegisterRequest(
        @NotBlank @Email String email,
        @NotBlank @Size(min = 8, max = 100) String password,
        String municipality,
        Sector sector,
        Boolean sectorAssumed,
        LanguageCode languageCode,
        Boolean reminderEnabled
) {
}
