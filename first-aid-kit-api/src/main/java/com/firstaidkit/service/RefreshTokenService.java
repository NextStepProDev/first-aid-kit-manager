package com.firstaidkit.service;

import com.firstaidkit.infrastructure.database.entity.RefreshTokenEntity;
import com.firstaidkit.infrastructure.database.entity.UserEntity;
import com.firstaidkit.infrastructure.database.repository.RefreshTokenRepository;
import com.firstaidkit.infrastructure.database.repository.UserRepository;
import com.firstaidkit.infrastructure.security.JwtTokenProvider;
import com.firstaidkit.infrastructure.security.TokenHashing;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.OffsetDateTime;

/**
 * Refresh tokens as server-side state: stored by hash, rotated on use, revocable.
 *
 * <p>Until V14_0 they were stateless JWTs. Every refresh minted a fresh 24-hour token while the old one
 * kept working, so a single stolen token could be renewed forever — and logout, a password change or
 * a reset could not end that session, because there was nothing on the server to delete.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class RefreshTokenService {

    /**
     * How long a rotated token stays acceptable. Two tabs share one refresh token and race to rotate
     * it; the tab that loses comes in seconds later with the rotated one and must not be logged out.
     */
    static final Duration ROTATION_GRACE = Duration.ofSeconds(30);

    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRepository userRepository;
    private final JwtTokenProvider jwtTokenProvider;

    /** Records a refresh token just issued to this user. */
    @Transactional
    public void store(Integer userId, String refreshToken) {
        OffsetDateTime now = OffsetDateTime.now();
        refreshTokenRepository.save(RefreshTokenEntity.builder()
                .tokenHash(TokenHashing.sha256Hex(refreshToken))
                .user(userRepository.getReferenceById(userId))
                .createdAt(now)
                .expiresAt(now.plus(Duration.ofMillis(jwtTokenProvider.getRefreshTokenExpirationMs())))
                .build());
    }

    /**
     * Accepts a refresh token for one rotation and returns its owner.
     *
     * <p>⚠️ {@code noRollbackFor}: the reuse branch revokes every session and THEN throws — under the
     * default rollback rule the revocation would be undone by the very exception announcing it.
     *
     * @throws BadCredentialsException when the token is unknown, expired, revoked or rotated too long ago
     */
    @Transactional(noRollbackFor = BadCredentialsException.class)
    public UserEntity consume(String refreshToken) {
        String hash = TokenHashing.sha256Hex(refreshToken);
        OffsetDateTime now = OffsetDateTime.now();
        RefreshTokenEntity token = refreshTokenRepository.findRefreshable(hash, now, now.minus(ROTATION_GRACE))
                .orElseThrow(() -> {
                    revokeOnReuse(hash, now);
                    return new BadCredentialsException("Invalid refresh token");
                });
        // Only the first use starts the grace window, so the token truly dies 30 s after it.
        if (token.getUsedAt() == null) {
            token.setUsedAt(now);
            refreshTokenRepository.save(token);
        }
        return token.getUser();
    }

    /** Logout of one device: that token stops working at once, the user's other sessions stay. */
    @Transactional
    public void revoke(String refreshToken) {
        refreshTokenRepository.findByTokenHash(TokenHashing.sha256Hex(refreshToken))
                .ifPresent(refreshTokenRepository::delete);
    }

    /** Ends every session of the user on every device (password change, password reset, reuse). */
    @Transactional
    public void revokeAll(Integer userId) {
        refreshTokenRepository.deleteAllByUserId(userId);
    }

    /**
     * A token that is not refreshable but DOES exist, unexpired and already rotated past the grace
     * window, is a token replayed after rotation: a thief using a copy, or the owner using it after the
     * thief rotated it. The two cannot be told apart, so every session of that person ends — the owner
     * logs in again, the thief does not get to. An unknown or expired token is not reuse.
     */
    private void revokeOnReuse(String hash, OffsetDateTime now) {
        refreshTokenRepository.findByTokenHash(hash)
                .filter(token -> token.getUsedAt() != null && token.getExpiresAt().isAfter(now))
                .ifPresent(token -> {
                    Integer userId = token.getUser().getUserId();
                    log.warn("REFRESH-TOKEN-REUSE: rotated refresh token presented again, all sessions revoked for user {}", userId);
                    refreshTokenRepository.deleteAllByUserId(userId);
                });
    }

    @Scheduled(cron = "0 15 * * * *") // Every hour, off the reset-token sweep at :00
    @Transactional
    public void cleanupExpired() {
        int deleted = refreshTokenRepository.deleteExpired(OffsetDateTime.now());
        if (deleted > 0) {
            log.info("Cleaned up {} expired refresh tokens", deleted);
        }
    }
}
