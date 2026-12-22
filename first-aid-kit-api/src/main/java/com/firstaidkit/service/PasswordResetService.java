package com.firstaidkit.service;

import com.firstaidkit.infrastructure.logging.LogMask;
import com.firstaidkit.controller.dto.auth.ChangePasswordRequest;
import com.firstaidkit.controller.dto.auth.ForgotPasswordRequest;
import com.firstaidkit.controller.dto.auth.ResetPasswordRequest;
import com.firstaidkit.infrastructure.security.TokenHashing;
import com.firstaidkit.domain.exception.InvalidTokenException;
import com.firstaidkit.domain.exception.PasswordMismatchException;
import com.firstaidkit.infrastructure.database.entity.PasswordResetTokenEntity;
import com.firstaidkit.infrastructure.database.entity.UserEntity;
import com.firstaidkit.infrastructure.database.repository.PasswordResetTokenRepository;
import com.firstaidkit.infrastructure.database.repository.UserRepository;
import com.firstaidkit.infrastructure.email.EmailService;
import com.firstaidkit.infrastructure.security.CurrentUserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.util.UriComponentsBuilder;

import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.util.Base64;

@Service
@RequiredArgsConstructor
@Slf4j
public class PasswordResetService {

    private static final int TOKEN_EXPIRATION_MINUTES = 30;
    private static final int TOKEN_LENGTH_BYTES = 32; // 256 bits

    private final PasswordResetTokenRepository tokenRepository;
    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final EmailService emailService;
    private final CurrentUserService currentUserService;
    private final RefreshTokenService refreshTokenService;
    private final CurrentPasswordGuard currentPasswordGuard;

    @Value("${app.frontend.url:}")
    private String frontendUrl;

    @Transactional
    public void initiatePasswordReset(ForgotPasswordRequest request, String baseUrl) {
        String email = request.getEmail();
        log.info("Password reset requested for email: {}", LogMask.email(email));

        UserEntity user = userRepository.findByEmail(email);

        if (user == null) {
            // Don't reveal whether email exists - protection against enumeration
            log.warn("Password reset requested for non-existent email: {}", LogMask.email(email));
            return;
        }

        // One link a minute: without the pause anyone could fill a stranger's inbox. Silent, like the
        // unknown address above, so the answer says nothing about the account.
        if (tokenRepository.existsByUser_UserIdAndUsedAtIsNullAndCreatedAtAfter(
                user.getUserId(), OffsetDateTime.now().minusMinutes(1))) {
            log.info("Password reset link already sent a moment ago for: {}", LogMask.email(email));
            return;
        }

        // Delete any existing tokens for this user
        tokenRepository.deleteAllByUserId(user.getUserId());

        // Generate secure token
        String token = generateSecureToken();

        // Only the hash is stored: the raw token goes out in the e-mail and nowhere else, so reading
        // the table does not hand out working reset links.
        PasswordResetTokenEntity tokenEntity = PasswordResetTokenEntity.builder()
                .token(TokenHashing.sha256Hex(token))
                .user(user)
                .expiresAt(OffsetDateTime.now().plusMinutes(TOKEN_EXPIRATION_MINUTES))
                .createdAt(OffsetDateTime.now())
                .build();

        tokenRepository.save(tokenEntity);
        log.info("Password reset token created for user: {}", user.getUserName());

        // Send email with reset link
        sendPasswordResetEmail(user, token, baseUrl);
    }

    @Transactional
    public void resetPassword(ResetPasswordRequest request) {
        // Validate passwords match
        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new PasswordMismatchException("Passwords do not match");
        }

        // Find and validate token
        PasswordResetTokenEntity tokenEntity = tokenRepository.findValidToken(
                TokenHashing.sha256Hex(request.getToken()),
                OffsetDateTime.now()
        ).orElseThrow(() -> new InvalidTokenException("Invalid or expired password reset token"));

        UserEntity user = tokenEntity.getUser();

        // Ensure new password is different from old
        if (passwordEncoder.matches(request.getNewPassword(), user.getPassword())) {
            throw new PasswordMismatchException("New password must be different from current password");
        }

        // Update password
        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        userRepository.save(user);

        // Mark token as used
        tokenEntity.setUsedAt(OffsetDateTime.now());
        tokenRepository.save(tokenEntity);

        // A reset is how someone takes back an account another person got into: every session ends.
        refreshTokenService.revokeAll(user.getUserId());

        log.info("Password reset successful for user: {}", user.getUserName());

        // Send confirmation email
        sendPasswordChangedConfirmationEmail(user);
    }

    @Transactional
    public UserEntity changePassword(ChangePasswordRequest request) {
        // Validate passwords match
        if (!request.getNewPassword().equals(request.getConfirmPassword())) {
            throw new PasswordMismatchException("Passwords do not match");
        }

        Integer userId = currentUserService.getCurrentUserId();
        UserEntity user = userRepository.findById(userId)
                .orElseThrow(() -> new IllegalStateException("User not found"));

        // Verify current password, counted against the login lockout
        currentPasswordGuard.check(user, request.getCurrentPassword());

        // Ensure new password is different from old
        if (passwordEncoder.matches(request.getNewPassword(), user.getPassword())) {
            throw new PasswordMismatchException("New password must be different from current password");
        }

        // Update password
        user.setPassword(passwordEncoder.encode(request.getNewPassword()));
        userRepository.save(user);

        // Changing the password is how a user secures a compromised account, so it must also cut the
        // sessions an attacker holds. The caller hands this device a fresh pair afterwards.
        refreshTokenService.revokeAll(user.getUserId());

        log.info("Password changed successfully for user: {}", user.getUserName());

        // Send confirmation email
        sendPasswordChangedConfirmationEmail(user);
        return user;
    }

    public boolean isTokenValid(String token) {
        return tokenRepository.findValidToken(TokenHashing.sha256Hex(token), OffsetDateTime.now()).isPresent();
    }

    @Scheduled(cron = "0 0 * * * *") // Every hour
    @Transactional
    public void cleanupExpiredTokens() {
        int deleted = tokenRepository.deleteExpiredTokens(OffsetDateTime.now());
        if (deleted > 0) {
            log.info("Cleaned up {} expired password reset tokens", deleted);
        }
    }

    private String generateSecureToken() {
        SecureRandom random = new SecureRandom();
        byte[] bytes = new byte[TOKEN_LENGTH_BYTES];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private void sendPasswordResetEmail(UserEntity user, String token, String baseUrl) {
        try {
            // Wybieramy bazowy adres (Frontend)
            String effectiveBaseUrl = (frontendUrl != null && !frontendUrl.isBlank()) ? frontendUrl : baseUrl;

            // Budujemy link bezpiecznie
            String resetLink = UriComponentsBuilder.fromUriString(effectiveBaseUrl) // To zadziała na 100%
                    .path("/reset-password")
                    .queryParam("token", token)
                    .build()
                    .toUriString();

            String subject = "\uD83D\uDD10 Password Reset Request - First Aid Kit";
            String body = buildPasswordResetEmailBody(
                    user.getName() != null ? user.getName() : user.getUserName(),
                    resetLink
            );
            emailService.sendEmail(user.getEmail(), subject, body);
            log.info("Password reset email sent to: {}", LogMask.email(user.getEmail()));
        } catch (Exception e) {
            log.error("Failed to send password reset email to {}: {}", LogMask.email(user.getEmail()), e.getMessage());
        }
    }

    private void sendPasswordChangedConfirmationEmail(UserEntity user) {
        try {
            String subject = "\u2705 Password Changed - First Aid Kit";
            String body = buildPasswordChangedEmailBody(
                    user.getName() != null ? user.getName() : user.getUserName()
            );
            emailService.sendEmail(user.getEmail(), subject, body);
        } catch (Exception e) {
            log.warn("Failed to send password change confirmation email to {}: {}", LogMask.email(user.getEmail()), e.getMessage());
        }
    }

    private String buildPasswordResetEmailBody(String name, String resetLink) {
        return """
            \uD83D\uDC4B Hello %s,

            \uD83D\uDD10 We received a request to reset your password for your First Aid Kit account.

            \uD83D\uDD17 Click the link below to reset your password:
            %s

            \u23F3 This link will expire in %d minutes.

            If you did not request a password reset, please ignore this email. Your password will remain unchanged.

            \uD83D\uDC9A Stay healthy!
            The First Aid Kit Team \uD83C\uDFE5
            """.formatted(name, resetLink, TOKEN_EXPIRATION_MINUTES);
    }

    private String buildPasswordChangedEmailBody(String name) {
        return """
            \uD83D\uDC4B Hello %s,

            \u2705 Your password has been successfully changed.

            \u26A0\uFE0F If you did not make this change, please contact our support team immediately.

            \uD83D\uDC9A Stay healthy!
            The First Aid Kit Team \uD83C\uDFE5
            """.formatted(name);
    }
}
