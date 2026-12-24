package com.tririvenord.preference;

import com.tririvenord.preference.dto.UserPreferenceRequest;
import com.tririvenord.preference.dto.UserPreferenceResponse;
import com.tririvenord.security.AppUserPrincipal;
import jakarta.validation.Valid;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/preferences")
public class UserPreferenceController {
    private final UserPreferenceService service;

    public UserPreferenceController(UserPreferenceService service) {
        this.service = service;
    }

    @GetMapping
    public UserPreferenceResponse get(@AuthenticationPrincipal AppUserPrincipal principal) {
        return service.describe(service.getForUser(principal.id()));
    }

    @PutMapping
    public UserPreferenceResponse update(
            @AuthenticationPrincipal AppUserPrincipal principal,
            @Valid @RequestBody UserPreferenceRequest request
    ) {
        return service.describe(service.update(principal.id(), request));
    }
}
