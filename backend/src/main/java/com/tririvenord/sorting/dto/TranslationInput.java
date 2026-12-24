package com.tririvenord.sorting.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public record TranslationInput(
        @NotBlank @Size(max = 255) String name,
        @NotBlank String instruction,
        String location,
        String availability,
        List<String> examples
) {
}
