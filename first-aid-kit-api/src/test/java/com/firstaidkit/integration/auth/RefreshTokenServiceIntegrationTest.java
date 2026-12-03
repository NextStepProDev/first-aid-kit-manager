package com.firstaidkit.integration.auth;

import com.firstaidkit.infrastructure.database.entity.UserEntity;
import com.firstaidkit.infrastructure.database.repository.RefreshTokenRepository;
import com.firstaidkit.infrastructure.security.TokenHashing;
import com.firstaidkit.integration.base.AbstractIntegrationTest;
import com.firstaidkit.service.RefreshTokenService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.BadCredentialsException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Refresh tokens as server-side state, against a real database: rotation, the grace window for racing
 * tabs, reuse detection and revocation. Until V14_0 none of this existed — a refresh token was a
 * stateless JWT that could be renewed forever and never revoked.
 */
class RefreshTokenServiceIntegrationTest extends AbstractIntegrationTest {

    @Autowired
    private RefreshTokenService refreshTokenService;
    @Autowired
    private RefreshTokenRepository refreshTokenRepository;
    @Autowired
    private JdbcTemplate jdbcTemplate;

    private UserEntity user;

    @BeforeEach
    void setUp() {
        refreshTokenRepository.deleteAll();
        user = getTestUser();
    }

    @Test
    void shouldStoreOnlyTheHashOfTheToken() {
        refreshTokenService.store(user.getUserId(), "raw-token-a");

        assertThat(refreshTokenRepository.findByTokenHash(TokenHashing.sha256Hex("raw-token-a"))).isPresent();
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM refresh_token WHERE token_hash = 'raw-token-a'", Integer.class)).isZero();
    }

    @Test
    void shouldHandBackTheOwnerOnConsume() {
        refreshTokenService.store(user.getUserId(), "raw-token-a");

        UserEntity owner = refreshTokenService.consume("raw-token-a");

        assertThat(owner.getUserId()).isEqualTo(user.getUserId());
    }

    /** Two tabs share one token and race to rotate it: the loser must not be logged out. */
    @Test
    void shouldAcceptARotatedTokenInsideTheGraceWindow() {
        refreshTokenService.store(user.getUserId(), "shared");
        refreshTokenService.consume("shared");

        assertThat(refreshTokenService.consume("shared").getUserId()).isEqualTo(user.getUserId());
    }

    /**
     * A rotated token replayed after the grace window is a stolen copy or the owner after the thief
     * rotated it — every session of that person ends, including ones on other devices.
     */
    @Test
    void shouldRevokeEverySessionWhenARotatedTokenIsReplayed() {
        refreshTokenService.store(user.getUserId(), "rotated");
        refreshTokenService.store(user.getUserId(), "other-device");
        refreshTokenService.consume("rotated");
        jdbcTemplate.update("UPDATE refresh_token SET used_at = now() - interval '1 minute' WHERE token_hash = ?",
                TokenHashing.sha256Hex("rotated"));

        assertThatThrownBy(() -> refreshTokenService.consume("rotated")).isInstanceOf(BadCredentialsException.class);

        assertThatThrownBy(() -> refreshTokenService.consume("other-device")).isInstanceOf(BadCredentialsException.class);
        assertThat(jdbcTemplate.queryForObject(
                "SELECT count(*) FROM refresh_token WHERE user_id = ?", Integer.class, user.getUserId())).isZero();
    }

    @Test
    void shouldKeepOtherSessionsWhenTheTokenIsMerelyUnknown() {
        refreshTokenService.store(user.getUserId(), "other-device");

        assertThatThrownBy(() -> refreshTokenService.consume("never-issued")).isInstanceOf(BadCredentialsException.class);

        assertThat(refreshTokenService.consume("other-device").getUserId()).isEqualTo(user.getUserId());
    }

    @Test
    void shouldNotTreatAnExpiredTokenAsReuse() {
        refreshTokenService.store(user.getUserId(), "expired");
        refreshTokenService.store(user.getUserId(), "other-device");
        jdbcTemplate.update("UPDATE refresh_token SET used_at = now() - interval '2 days', expires_at = now() - interval '1 day' "
                + "WHERE token_hash = ?", TokenHashing.sha256Hex("expired"));

        assertThatThrownBy(() -> refreshTokenService.consume("expired")).isInstanceOf(BadCredentialsException.class);

        assertThat(refreshTokenService.consume("other-device").getUserId()).isEqualTo(user.getUserId());
    }

    /** Logout ends that device only — and immediately, not after the grace window. */
    @Test
    void shouldEndOnlyThatSessionOnLogout() {
        refreshTokenService.store(user.getUserId(), "this-device");
        refreshTokenService.store(user.getUserId(), "other-device");

        refreshTokenService.revoke("this-device");

        assertThatThrownBy(() -> refreshTokenService.consume("this-device")).isInstanceOf(BadCredentialsException.class);
        assertThat(refreshTokenService.consume("other-device").getUserId()).isEqualTo(user.getUserId());
    }

    @Test
    void shouldEndEverySessionOnRevokeAll() {
        refreshTokenService.store(user.getUserId(), "device-a");
        refreshTokenService.store(user.getUserId(), "device-b");

        refreshTokenService.revokeAll(user.getUserId());

        assertThatThrownBy(() -> refreshTokenService.consume("device-a")).isInstanceOf(BadCredentialsException.class);
        assertThatThrownBy(() -> refreshTokenService.consume("device-b")).isInstanceOf(BadCredentialsException.class);
    }
}
