package com.firstaidkit.unit.security;

import com.firstaidkit.infrastructure.security.CustomUserDetails;
import com.firstaidkit.infrastructure.security.JwtTokenProvider;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JwtTokenProviderTest {

    private static final String SECRET = "test-secret-key-that-is-at-least-32-bytes-long!!";

    private final JwtTokenProvider provider = new JwtTokenProvider(SECRET, 900_000, 86_400_000, "firstaidkit.pl");

    @Test
    void shouldNeverIssueTheSameTokenTwice() {
        // Same person, same second: iat has whole-second resolution, so without a jti both tokens were
        // byte-identical — and the refresh token table keys on the token's hash.
        CustomUserDetails user = user();

        String first = provider.generateRefreshTokenFromUserDetails(user);
        String second = provider.generateRefreshTokenFromUserDetails(user);

        assertThat(first).isNotEqualTo(second);
    }

    @Test
    void shouldAcceptItsOwnTokens() {
        String token = provider.generateAccessTokenFromUserDetails(user());

        assertThat(provider.validateToken(token)).isTrue();
    }

    @Test
    void shouldRefuseATokenFromAnotherIssuerSharingTheSecret() {
        JwtTokenProvider other = new JwtTokenProvider(SECRET, 900_000, 86_400_000, "someone-else");
        String foreign = other.generateAccessTokenFromUserDetails(user());

        assertThat(provider.validateToken(foreign)).isFalse();
    }

    private static CustomUserDetails user() {
        CustomUserDetails user = mock(CustomUserDetails.class);
        when(user.getUsername()).thenReturn("jan@example.com");
        when(user.getUserId()).thenReturn(7);
        when(user.getEmail()).thenReturn("jan@example.com");
        when(user.getAuthorities()).thenAnswer(inv -> List.of(new SimpleGrantedAuthority("ROLE_USER")));
        return user;
    }
}
