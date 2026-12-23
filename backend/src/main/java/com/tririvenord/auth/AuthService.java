package com.tririvenord.auth;

import com.tririvenord.auth.dto.AuthResponse;
import com.tririvenord.auth.dto.LoginRequest;
import com.tririvenord.auth.dto.RegisterRequest;
import com.tririvenord.common.Role;
import com.tririvenord.preference.UserPreferenceService;
import com.tririvenord.security.JwtService;
import com.tririvenord.user.AppUser;
import com.tririvenord.user.AppUserMapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AuthService {
    private final AppUserMapper appUserMapper;
    private final UserPreferenceService userPreferences;
    private final PasswordEncoder passwordEncoder;
    private final AuthenticationManager authenticationManager;
    private final JwtService jwtService;

    public AuthService(
            AppUserMapper appUserMapper,
            UserPreferenceService userPreferences,
            PasswordEncoder passwordEncoder,
            AuthenticationManager authenticationManager,
            JwtService jwtService
    ) {
        this.appUserMapper = appUserMapper;
        this.userPreferences = userPreferences;
        this.passwordEncoder = passwordEncoder;
        this.authenticationManager = authenticationManager;
        this.jwtService = jwtService;
    }

    /** One transaction: a town or sector that does not exist must not leave half an account behind. */
    @Transactional
    public AuthResponse register(RegisterRequest request) {
        String normalizedEmail = request.email().trim().toLowerCase();

        if (appUserMapper.findByEmail(normalizedEmail).isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An account already exists for this email.");
        }

        try {
            appUserMapper.insert(normalizedEmail, passwordEncoder.encode(request.password()), Role.USER);
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An account already exists for this email.");
        }

        AppUser created = appUserMapper.findByEmail(normalizedEmail)
                .orElseThrow(() -> new IllegalStateException("User was not persisted"));

        // Through the service, so a new account gets the city the resident had
        // chosen, or else the default one, and a sector that city has.
        userPreferences.insertFor(created.id(), request.municipality(), request.sector(),
                request.sectorAssumed(), request.languageCode(), request.reminderEnabled());

        String token = jwtService.generateToken(created.id(), created.email(), created.role());
        return new AuthResponse(token, created.id(), created.email(), created.role());
    }

    public AuthResponse login(LoginRequest request) {
        String normalizedEmail = request.email().trim().toLowerCase();

        try {
            authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(normalizedEmail, request.password())
            );
        } catch (BadCredentialsException ex) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password.");
        }

        AppUser user = appUserMapper.findByEmail(normalizedEmail)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password."));

        String token = jwtService.generateToken(user.id(), user.email(), user.role());
        return new AuthResponse(token, user.id(), user.email(), user.role());
    }
}
