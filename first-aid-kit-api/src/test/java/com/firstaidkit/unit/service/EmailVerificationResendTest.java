package com.firstaidkit.unit.service;

import com.firstaidkit.infrastructure.database.entity.UserEntity;
import com.firstaidkit.infrastructure.database.repository.EmailVerificationTokenRepository;
import com.firstaidkit.infrastructure.database.repository.UserRepository;
import com.firstaidkit.infrastructure.email.EmailService;
import com.firstaidkit.service.EmailVerificationService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class EmailVerificationResendTest {

    @Mock
    private EmailVerificationTokenRepository tokenRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private EmailService emailService;
    @InjectMocks
    private EmailVerificationService service;

    private void inactiveUser() {
        when(userRepository.findByEmail("a@example.com")).thenReturn(UserEntity.builder()
                .userId(1).userName("tester").name("Test").email("a@example.com").active(false).build());
    }

    @Test
    void shouldSendNothingWhenALinkWentOutAMomentAgo() {
        inactiveUser();
        when(tokenRepository.existsByUser_UserIdAndCreatedAtAfter(eq(1), any())).thenReturn(true);

        service.resendVerification("a@example.com");

        verify(emailService, never()).sendEmail(anyString(), anyString(), anyString());
    }

    @Test
    void shouldSendANewLinkOtherwise() {
        inactiveUser();

        service.resendVerification("a@example.com");

        verify(emailService).sendEmail(eq("a@example.com"), anyString(), anyString());
    }
}
