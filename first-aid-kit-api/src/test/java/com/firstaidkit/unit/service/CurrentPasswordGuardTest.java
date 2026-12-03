package com.firstaidkit.unit.service;

import com.firstaidkit.domain.exception.AccountLockedException;
import com.firstaidkit.domain.exception.InvalidPasswordException;
import com.firstaidkit.infrastructure.database.entity.UserEntity;
import com.firstaidkit.service.CurrentPasswordGuard;
import com.firstaidkit.service.LoginAttemptService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CurrentPasswordGuardTest {

    @Mock
    private PasswordEncoder passwordEncoder;

    @Mock
    private LoginAttemptService loginAttemptService;

    @InjectMocks
    private CurrentPasswordGuard guard;

    private UserEntity user(int failedAttempts, OffsetDateTime lockedUntil) {
        return UserEntity.builder()
                .userId(7)
                .email("user@example.com")
                .password("hash")
                .failedLoginAttempts(failedAttempts)
                .lockedUntil(lockedUntil)
                .build();
    }

    @Test
    void shouldResetTheCallersCopyTooWhenPasswordIsRight() {
        // The reset runs in its own transaction; a caller that then saves its copy (password change
        // writes every column) must not write the old count back.
        UserEntity user = user(3, null);
        when(passwordEncoder.matches("right", "hash")).thenReturn(true);

        guard.check(user, "right");

        verify(loginAttemptService).resetFailedAttempts(7);
        assertThat(user.getFailedLoginAttempts()).isZero();
        assertThat(user.getLockedUntil()).isNull();
    }

    @Test
    void shouldCountWrongPasswordTowardsLockout() {
        UserEntity user = user(0, null);
        when(passwordEncoder.matches("wrong", "hash")).thenReturn(false);
        when(loginAttemptService.handleFailedLogin("user@example.com"))
                .thenReturn(new LoginAttemptService.LoginAttemptResult(false, 0));

        assertThatThrownBy(() -> guard.check(user, "wrong")).isInstanceOf(InvalidPasswordException.class);
        verify(loginAttemptService).handleFailedLogin("user@example.com");
    }

    @Test
    void shouldReportLockWhenTheWrongPasswordLocksTheAccount() {
        UserEntity user = user(4, null);
        when(passwordEncoder.matches("wrong", "hash")).thenReturn(false);
        when(loginAttemptService.handleFailedLogin("user@example.com"))
                .thenReturn(new LoginAttemptService.LoginAttemptResult(true, 15));

        assertThatThrownBy(() -> guard.check(user, "wrong")).isInstanceOf(AccountLockedException.class);
    }

    @Test
    void shouldRefuseWhileLockedWithoutCheckingThePassword() {
        UserEntity user = user(5, OffsetDateTime.now().plusMinutes(10));

        assertThatThrownBy(() -> guard.check(user, "right")).isInstanceOf(AccountLockedException.class);
        verify(passwordEncoder, never()).matches(any(), any());
    }
}
