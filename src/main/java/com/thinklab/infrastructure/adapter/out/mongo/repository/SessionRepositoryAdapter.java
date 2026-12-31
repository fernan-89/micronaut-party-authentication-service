package com.thinklab.infrastructure.adapter.out.mongo.repository;

import com.mongodb.ErrorCategory;
import com.mongodb.MongoWriteException;
import com.thinklab.domain.model.RefreshTokenRecord;
import com.thinklab.domain.model.RevokedSession;
import com.thinklab.domain.repository.SessionRepository;
import com.thinklab.infrastructure.adapter.out.mongo.entity.RefreshTokenEntity;
import com.thinklab.infrastructure.adapter.out.mongo.entity.RevokedSessionEntity;
import jakarta.inject.Singleton;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Instant;
import java.util.Collection;
import java.util.Objects;
import java.util.UUID;

/** Mongo adapter for refresh tokens and revoked sessions. */
@Singleton
public class SessionRepositoryAdapter implements SessionRepository {

    private final RefreshTokenMongoRepository refreshTokens;
    private final RevokedSessionMongoRepository revokedSessions;
    private final AccessKeyMongoRepository accessKeys;

    public SessionRepositoryAdapter(RefreshTokenMongoRepository refreshTokens, RevokedSessionMongoRepository revokedSessions, AccessKeyMongoRepository accessKeys) {
        this.refreshTokens = Objects.requireNonNull(refreshTokens, "Infrastructure constraint violated: RefreshTokenMongoRepository cannot be null.");
        this.revokedSessions = Objects.requireNonNull(revokedSessions, "Infrastructure constraint violated: RevokedSessionMongoRepository cannot be null.");
        this.accessKeys = Objects.requireNonNull(accessKeys, "Infrastructure constraint violated: AccessKeyMongoRepository cannot be null.");
    }

    @Override
    public Mono<Void> saveRefreshToken(RefreshTokenRecord record) {
        Objects.requireNonNull(record, "Infrastructure constraint violated: Refresh token record is mandatory.");
        return refreshTokens.save(RefreshTokenEntity.fromDomain(record)).then();
    }

    @Override
    public Mono<RefreshTokenRecord> findRefreshToken(String tokenHash) {
        Objects.requireNonNull(tokenHash, "Infrastructure constraint violated: Token hash is mandatory.");
        return refreshTokens.findByTokenHash(tokenHash).map(RefreshTokenEntity::toDomain);
    }

    @Override
    public Mono<Boolean> markRefreshTokenUsed(String tokenHash) {
        Objects.requireNonNull(tokenHash, "Infrastructure constraint violated: Token hash is mandatory.");
        return refreshTokens.findByTokenHash(tokenHash)
                .flatMap(entity -> entity.used()
                        ? Mono.just(false)
                        : refreshTokens.update(entity.asUsed()).thenReturn(true))
                // A concurrent rotation loses the optimistic-lock race: only one caller may win.
                .onErrorReturn(false)
                .defaultIfEmpty(false);
    }

    @Override
    public Mono<Void> revokeSession(String sessionId, Instant revokedAt) {
        Objects.requireNonNull(sessionId, "Infrastructure constraint violated: Session ID is mandatory.");
        Objects.requireNonNull(revokedAt, "Infrastructure constraint violated: Revocation time is mandatory.");
        return revokedSessions.existsBySessionId(sessionId)
                .flatMap(exists -> exists ? Mono.<RevokedSessionEntity>empty() : revokedSessions.save(RevokedSessionEntity.of(sessionId, revokedAt)))
                // Two concurrent revocations can both pass the existence check; the unique index on sessionId
                // (created since thinklab-service-kit 0.5.0) then rejects the second insert. The session is
                // revoked either way, so that is success, not an error.
                .onErrorResume(SessionRepositoryAdapter::isDuplicateKey, e -> Mono.empty())
                .then();
    }

    static boolean isDuplicateKey(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t instanceof MongoWriteException write && write.getError().getCategory() == ErrorCategory.DUPLICATE_KEY) {
                return true;
            }
        }
        return false;
    }

    @Override
    public Mono<Boolean> isSessionRevoked(String sessionId) {
        Objects.requireNonNull(sessionId, "Infrastructure constraint violated: Session ID is mandatory.");
        return revokedSessions.existsBySessionId(sessionId);
    }

    @Override
    public Flux<String> findSessionIdsByUserId(UUID userId) {
        Objects.requireNonNull(userId, "Infrastructure constraint violated: User ID is mandatory.");
        return refreshTokens.findByUserId(userId).map(RefreshTokenEntity::sessionId).distinct()
                .concatWith(accessKeys.findByUserId(userId).map(key -> key.toDomain().sessionId()));
    }

    @Override
    public Flux<String> findRevokedAmong(Collection<String> sessionIds) {
        return sessionIds.isEmpty() ? Flux.empty() : revokedSessions.findBySessionIdIn(sessionIds).map(RevokedSessionEntity::sessionId);
    }

    @Override
    public Flux<RevokedSession> findRevokedSince(Instant since) {
        Objects.requireNonNull(since, "Infrastructure constraint violated: Instant is mandatory.");
        return revokedSessions.findByRevokedAtGreaterThanEquals(since).map(RevokedSessionEntity::toDomain);
    }
}
