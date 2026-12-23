package com.tririvenord.auth;

import com.tririvenord.auth.dto.AuthResponse;
import com.tririvenord.auth.dto.LoginRequest;
import com.tririvenord.auth.dto.RegisterRequest;
import com.tririvenord.common.LanguageCode;
import com.tririvenord.common.Role;
import com.tririvenord.common.Sector;
import com.tririvenord.preference.UserPreferenceService;
import com.tririvenord.security.JwtProperties;
import com.tririvenord.security.JwtService;
import com.tririvenord.user.AppUser;
import com.tririvenord.user.AppUserMapper;
import io.jsonwebtoken.Claims;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AuthServiceTest {
    @Mock
    private AppUserMapper appUserMapper;
    @Mock
    private UserPreferenceService userPreferences;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private AuthenticationManager authenticationManager;
    private JwtService jwtService;

    private AuthService authService;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        jwtService = new JwtService(new JwtProperties(
                "tri-rive-nord-test",
                "unit-test-secret-key-must-be-long-enough-for-hmac-sha",
                60
        ));
        authService = new AuthService(appUserMapper, userPreferences, passwordEncoder, authenticationManager, jwtService);
    }

    @Test
    void registerCreatesUserWithTheSettingsTheyHadChosenAndReturnsToken() {
        AppUser created = new AppUser(7L, "new@example.com", "hashed", Role.USER, Instant.now(), Instant.now());
        when(appUserMapper.findByEmail("new@example.com"))
                .thenReturn(Optional.empty())
                .thenReturn(Optional.of(created));
        when(passwordEncoder.encode("password123")).thenReturn("hashed");

        AuthResponse response = authService.register(new RegisterRequest("new@example.com", "password123",
                "rosemere", Sector.of("secteur-2"), true, LanguageCode.en, false));

        Optional<Claims> claims = jwtService.parseClaims(response.token());
        assertThat(claims).isPresent();
        assertThat(claims.get().getSubject()).isEqualTo("7");
        assertThat(claims.get().get("email", String.class)).isEqualTo("new@example.com");
        assertThat(claims.get().get("role", String.class)).isEqualTo("USER");
        assertThat(response.userId()).isEqualTo(7L);
        assertThat(response.role()).isEqualTo(Role.USER);
        verify(appUserMapper).insert("new@example.com", "hashed", Role.USER);
        // Through the service, which checks the town and the sector. This used
        // to pass nothing on, so every account started in Blainville.
        verify(userPreferences).insertFor(7L, "rosemere", Sector.of("secteur-2"), true, LanguageCode.en, false);
    }

    @Test
    void registerRejectsAnEmailThatIsAlreadyRegistered() {
        AppUser existing = new AppUser(1L, "taken@example.com", "hash", Role.USER, Instant.now(), Instant.now());
        when(appUserMapper.findByEmail("taken@example.com")).thenReturn(Optional.of(existing));

        assertThatThrownBy(() -> authService.register(new RegisterRequest("taken@example.com", "password123",
                null, null, null, null, null)))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("already exists");
    }

    @Test
    void loginRejectsBadCredentials() {
        when(authenticationManager.authenticate(any())).thenThrow(new BadCredentialsException("bad"));

        assertThatThrownBy(() -> authService.login(new LoginRequest("someone@example.com", "wrong")))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("Invalid email or password");
    }
}
