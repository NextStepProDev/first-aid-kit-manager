package com.firstaidkit.service;

import com.firstaidkit.infrastructure.logging.LogMask;
import com.firstaidkit.controller.dto.auth.*;
import com.firstaidkit.domain.exception.AccountLockedException;
import com.firstaidkit.infrastructure.database.entity.RoleEntity;
import com.firstaidkit.infrastructure.database.entity.UserEntity;
import com.firstaidkit.infrastructure.database.repository.DrugRepository;
import com.firstaidkit.infrastructure.database.repository.RoleRepository;
import com.firstaidkit.infrastructure.database.repository.UserRepository;
import com.firstaidkit.infrastructure.security.CurrentUserService;
import com.firstaidkit.infrastructure.security.CustomUserDetailService;
import com.firstaidkit.infrastructure.security.CustomUserDetails;
import com.firstaidkit.infrastructure.security.JwtTokenProvider;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthService {

    private final AuthenticationManager authenticationManager;
    private final JwtTokenProvider jwtTokenProvider;
    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final DrugRepository drugRepository;
    private final PasswordEncoder passwordEncoder;
    private final CustomUserDetailService userDetailService;
    private final CurrentUserService currentUserService;
    private final EmailVerificationService emailVerificationService;
    private final LoginAttemptService loginAttemptService;
    private final RefreshTokenService refreshTokenService;
    private final CurrentPasswordGuard currentPasswordGuard;

    @Value("${app.admin.email}")
    private String adminEmail;

    @Transactional
    public JwtResponse login(LoginRequest request) {
        UserEntity existingUser = userRepository.findByEmail(request.getEmail());
        if (existingUser != null && existingUser.isAccountLocked()) {
            long minutesLeft = java.time.Duration.between(
                    OffsetDateTime.now(), existingUser.getLockedUntil()).toMinutes() + 1;
            log.warn("Login attempt on locked account: {}", LogMask.email(request.getEmail()));
            throw new AccountLockedException("Account is locked", minutesLeft);
        }

        try {
            Authentication authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(request.getEmail(), request.getPassword())
            );

            CustomUserDetails userDetails = (CustomUserDetails) authentication.getPrincipal();
            String accessToken = jwtTokenProvider.generateAccessToken(authentication);
            String refreshToken = jwtTokenProvider.generateRefreshToken(authentication);
            refreshTokenService.store(userDetails.getUserId(), refreshToken);

            loginAttemptService.resetFailedAttempts(userDetails.getUserId());
            updateLastLogin(userDetails.getUserId());

            log.info("User logged in successfully: {}", LogMask.email(request.getEmail()));

            return JwtResponse.of(
                    accessToken,
                    refreshToken,
                    userDetails.getUserId(),
                    userDetails.getUsername(),
                    userDetails.getEmail()
            );
        } catch (DisabledException e) {
            throw new DisabledException("Account inactive");
        } catch (BadCredentialsException e) {
            LoginAttemptService.LoginAttemptResult result = loginAttemptService.handleFailedLogin(request.getEmail());
            if (result.locked()) {
                throw new AccountLockedException("Account is locked", result.lockoutMinutes());
            }
            throw new BadCredentialsException("Invalid email or password");
        }
    }

    private void updateLastLogin(Integer userId) {
        userRepository.findById(userId).ifPresent(user -> {
            user.setLastLogin(OffsetDateTime.now());
            userRepository.save(user);
        });
    }

    @Transactional
    public MessageResponse register(RegisterRequest request) {
        if (userRepository.existsByUserName(request.getUsername())) {
            throw new IllegalArgumentException("Username already exists");
        }

        if (userRepository.existsByEmail(request.getEmail())) {
            throw new IllegalArgumentException("Email already exists");
        }

        RoleEntity userRole = roleRepository.findByRole("USER")
                .orElseThrow(() -> new IllegalStateException("Default USER role not found"));

        Set<RoleEntity> roles = new HashSet<>();
        roles.add(userRole);

        // Auto-grant ADMIN role if registering with configured admin email
        if (request.getEmail().equalsIgnoreCase(adminEmail)) {
            roleRepository.findByRole("ADMIN").ifPresent(adminRole -> {
                roles.add(adminRole);
                log.info("Granted ADMIN role to user with configured admin email: {}", LogMask.email(request.getEmail()));
            });
        }

        UserEntity user = UserEntity.builder()
                .userName(request.getUsername())
                .email(request.getEmail())
                .password(passwordEncoder.encode(request.getPassword()))
                .name(request.getName())
                .active(false)
                .role(roles)
                .language(request.getLanguage() != null ? request.getLanguage() : "pl")
                .createdAt(OffsetDateTime.now())
                .build();

        UserEntity savedUser = userRepository.save(user);
        log.info("New user registered: {}", savedUser.getUserName());

        emailVerificationService.createVerificationToken(savedUser);

        return MessageResponse.of("Registration successful. Check your email to activate your account.");
    }

    public JwtResponse refreshToken(RefreshTokenRequest request) {
        String refreshToken = request.getRefreshToken();

        if (!jwtTokenProvider.validateToken(refreshToken)) {
            throw new BadCredentialsException("Invalid refresh token");
        }

        if (!jwtTokenProvider.isRefreshToken(refreshToken)) {
            throw new BadCredentialsException("Token is not a refresh token");
        }

        // The signature only proves we minted it; the table says whether it is still a live session.
        UserEntity user = refreshTokenService.consume(refreshToken);
        // A lockout must stop the sessions too, not only new logins.
        if (user.isAccountLocked()) {
            throw new BadCredentialsException("Account is locked");
        }

        log.info("Token refreshed with rotation for user {}", user.getUserId());
        return issueTokens(user);
    }

    /**
     * A fresh access + refresh pair for this user, with the refresh token recorded. Used by refresh and
     * by password change, which revokes every session and hands the current device a new one.
     */
    public JwtResponse issueTokens(UserEntity user) {
        CustomUserDetails userDetails = (CustomUserDetails) userDetailService.loadUserByUsername(user.getEmail());
        String accessToken = jwtTokenProvider.generateAccessTokenFromUserDetails(userDetails);
        String refreshToken = jwtTokenProvider.generateRefreshTokenFromUserDetails(userDetails);
        refreshTokenService.store(userDetails.getUserId(), refreshToken);
        return JwtResponse.of(
                accessToken,
                refreshToken,
                userDetails.getUserId(),
                userDetails.getUsername(),
                userDetails.getEmail()
        );
    }

    /** Ends this device's session on the server. Idempotent: an unknown token changes nothing. */
    public void logout(String refreshToken) {
        refreshTokenService.revoke(refreshToken);
    }

    @Transactional
    @CacheEvict(value = {"drugById", "drugsSearch", "drugStatistics"}, allEntries = true)
    public void deleteAccount(DeleteAccountRequest request) {
        Integer userId = currentUserService.getCurrentUserId();
        String userEmail = currentUserService.getCurrentUserEmail();

        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalStateException("User not found"));

        currentPasswordGuard.check(user, request.getPassword());

        log.info("Deleting account for user: {}", LogMask.email(userEmail));

        drugRepository.deleteAllByOwnerUserId(userId);
        log.info("Deleted all drugs for user: {}", LogMask.email(userEmail));

        userRepository.delete(user);
        log.info("Deleted user account: {}", LogMask.email(userEmail));

        SecurityContextHolder.clearContext();
    }

    @Transactional(readOnly = true)
    public UserProfileResponse getCurrentUserProfile() {
        Integer userId = currentUserService.getCurrentUserId();

        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalStateException("User not found"));

        Set<String> roles = user.getRole().stream()
                .map(RoleEntity::getRole)
                .collect(Collectors.toSet());

        return UserProfileResponse.builder()
                .userId(user.getUserId())
                .username(user.getUserName())
                .email(user.getEmail())
                .name(user.getName())
                .roles(roles)
                .createdAt(user.getCreatedAt())
                .lastLogin(user.getLastLogin())
                .alertsEnabled(user.getAlertsEnabled())
                .language(user.getLanguage())
                .build();
    }

    @Transactional
    public UserProfileResponse updateProfile(UpdateProfileRequest request) {
        Integer userId = currentUserService.getCurrentUserId();
        String currentUsername = currentUserService.getCurrentUsername();

        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalStateException("User not found"));

        // Check if username is being changed and if the new one already exists
        if (!currentUsername.equals(request.username()) && userRepository.existsByUserName(request.username())) {
            throw new IllegalArgumentException("Username already exists");
        }

        user.setUserName(request.username());
        user.setName(request.name());

        UserEntity savedUser = userRepository.save(user);
        log.info("Profile updated for user: {}", LogMask.email(savedUser.getEmail()));

        Set<String> roles = savedUser.getRole().stream()
                .map(RoleEntity::getRole)
                .collect(Collectors.toSet());

        return UserProfileResponse.builder()
                .userId(savedUser.getUserId())
                .username(savedUser.getUserName())
                .email(savedUser.getEmail())
                .name(savedUser.getName())
                .roles(roles)
                .createdAt(savedUser.getCreatedAt())
                .lastLogin(savedUser.getLastLogin())
                .alertsEnabled(savedUser.getAlertsEnabled())
                .language(savedUser.getLanguage())
                .build();
    }

    @Transactional
    public UserProfileResponse updateAlertsEnabled(boolean enabled) {
        Integer userId = currentUserService.getCurrentUserId();

        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalStateException("User not found"));

        user.setAlertsEnabled(enabled);
        UserEntity savedUser = userRepository.save(user);
        log.info("Alerts enabled set to {} for user: {}", enabled, LogMask.email(savedUser.getEmail()));

        Set<String> roles = savedUser.getRole().stream()
                .map(RoleEntity::getRole)
                .collect(Collectors.toSet());

        return UserProfileResponse.builder()
                .userId(savedUser.getUserId())
                .username(savedUser.getUserName())
                .email(savedUser.getEmail())
                .name(savedUser.getName())
                .roles(roles)
                .createdAt(savedUser.getCreatedAt())
                .lastLogin(savedUser.getLastLogin())
                .alertsEnabled(savedUser.getAlertsEnabled())
                .language(savedUser.getLanguage())
                .build();
    }

    @Transactional
    public UserProfileResponse updateLanguage(String language) {
        Integer userId = currentUserService.getCurrentUserId();

        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalStateException("User not found"));

        user.setLanguage(language);
        UserEntity savedUser = userRepository.save(user);
        log.info("Language set to {} for user: {}", language, LogMask.email(savedUser.getEmail()));

        Set<String> roles = savedUser.getRole().stream()
                .map(RoleEntity::getRole)
                .collect(Collectors.toSet());

        return UserProfileResponse.builder()
                .userId(savedUser.getUserId())
                .username(savedUser.getUserName())
                .email(savedUser.getEmail())
                .name(savedUser.getName())
                .roles(roles)
                .createdAt(savedUser.getCreatedAt())
                .lastLogin(savedUser.getLastLogin())
                .alertsEnabled(savedUser.getAlertsEnabled())
                .language(savedUser.getLanguage())
                .build();
    }
}
