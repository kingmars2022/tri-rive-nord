package com.tririvenord.notice.dto;

import jakarta.validation.constraints.Size;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

public record NoticeRequest(
        @NotNull LocalDate startsOn,
        @NotNull LocalDate endsOn,
        @NotBlank @Size(max = 255) String titleFr,
        @NotBlank @Size(max = 255) String titleEn,
        @NotBlank @Size(max = 255) String titleZh,
        @NotBlank String bodyFr,
        @NotBlank String bodyEn,
        @NotBlank String bodyZh,
        @Size(max = 1000) String sourceUrl,
        boolean active
) {
}
