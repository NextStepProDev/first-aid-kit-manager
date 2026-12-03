package com.firstaidkit.service;

import com.firstaidkit.domain.exception.AccountLockedException;
import com.firstaidkit.domain.exception.InvalidPasswordException;
import com.firstaidkit.infrastructure.database.entity.UserEntity;
import lombok.RequiredArgsConstructor;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.OffsetDateTime;

/**
 * The current-password check for a signed-in user (password change, account deletion), under the same
 * lockout as login: refused while locked, counted when wrong, reset when right.
 *
 * <p>Without the count these endpoints were an unlimited password oracle for anyone holding a stolen
 * access token. The count is written by {@link LoginAttemptService} in a transaction of its own
 * ({@code REQUIRES_NEW}): the refusal below rolls the caller's transaction back, and the count must
 * survive that.
 *
 * <p>The lock is reported before the password is checked, the reverse of login: here the caller is
 * already signed in as this account, so the notice reveals nothing.
 */
@Component
@RequiredArgsConstructor
public class CurrentPasswordGuard {

    private final PasswordEncoder passwordEncoder;
    private final LoginAttemptService loginAttemptService;

    public void check(UserEntity user, String password) {
        if (user.isAccountLocked()) {
            throw new AccountLockedException("Account is locked", minutesLeft(user));
        }
        if (password == null || !passwordEncoder.matches(password, user.getPassword())) {
            LoginAttemptService.LoginAttemptResult result = loginAttemptService.handleFailedLogin(user.getEmail());
            if (result.locked()) {
                throw new AccountLockedException("Account is locked", result.lockoutMinutes());
            }
            throw new InvalidPasswordException("Current password is incorrect");
        }
        if (user.getFailedLoginAttempts() != null && user.getFailedLoginAttempts() > 0) {
            loginAttemptService.resetFailedAttempts(user.getUserId());
            // The reset above runs in a transaction of its own; the caller's copy still holds the old
            // count, and a caller that saves the user (password change writes every column) would put
            // that count straight back.
            user.resetFailedAttempts();
        }
    }

    private static long minutesLeft(UserEntity user) {
        return Duration.between(OffsetDateTime.now(), user.getLockedUntil()).toMinutes() + 1;
    }
}
