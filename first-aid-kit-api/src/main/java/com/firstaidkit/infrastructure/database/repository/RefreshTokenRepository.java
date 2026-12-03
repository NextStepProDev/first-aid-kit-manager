package com.firstaidkit.infrastructure.database.repository;

import com.firstaidkit.infrastructure.database.entity.RefreshTokenEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.Optional;

@Repository
public interface RefreshTokenRepository extends JpaRepository<RefreshTokenEntity, Integer> {

    Optional<RefreshTokenEntity> findByTokenHash(String tokenHash);

    /**
     * Not expired and either unused or rotated within the grace window. Two browser tabs share one
     * refresh token and race to rotate it; without the window the tab that loses is logged out.
     */
    // JOIN FETCH: the owner is read after this service's transaction has ended (lock check, new pair),
    // so a lazy proxy would only work for as long as open-in-view happens to stay on.
    @Query("SELECT t FROM RefreshTokenEntity t JOIN FETCH t.user WHERE t.tokenHash = :tokenHash AND t.expiresAt > :now " +
           "AND (t.usedAt IS NULL OR t.usedAt > :graceThreshold)")
    Optional<RefreshTokenEntity> findRefreshable(@Param("tokenHash") String tokenHash,
                                                 @Param("now") OffsetDateTime now,
                                                 @Param("graceThreshold") OffsetDateTime graceThreshold);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM RefreshTokenEntity t WHERE t.user.userId = :userId")
    int deleteAllByUserId(@Param("userId") Integer userId);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("DELETE FROM RefreshTokenEntity t WHERE t.expiresAt < :now")
    int deleteExpired(@Param("now") OffsetDateTime now);
}
