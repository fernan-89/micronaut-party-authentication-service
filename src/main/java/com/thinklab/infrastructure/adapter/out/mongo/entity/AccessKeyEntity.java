package com.thinklab.infrastructure.adapter.out.mongo.entity;

import com.thinklab.domain.model.AccessKey;
import io.micronaut.core.annotation.Introspected;
import io.micronaut.data.annotation.Id;
import io.micronaut.data.annotation.Index;
import io.micronaut.data.annotation.Indexes;
import io.micronaut.data.annotation.MappedEntity;
import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

/** Persisted access key. It never changes: cancelling one is a revoked session (ADR-025). */
@Serdeable
@Introspected
@MappedEntity("access_keys")
@Indexes(@Index(columns = {"keyHash"}, unique = true))
public record AccessKeyEntity(
        @Id
        UUID id,
        String name,
        String keyHash,
        UUID userId,
        UUID organisationId,
        Instant createdAt,
        Instant expiresAt
) {
    public AccessKeyEntity {
        Objects.requireNonNull(id, "Persistence Invariant Violation: ID cannot be null.");
        Objects.requireNonNull(name, "Persistence Invariant Violation: Name cannot be null.");
        Objects.requireNonNull(keyHash, "Persistence Invariant Violation: Key hash cannot be null.");
        Objects.requireNonNull(userId, "Persistence Invariant Violation: User ID cannot be null.");
        Objects.requireNonNull(organisationId, "Persistence Invariant Violation: Organisation ID cannot be null.");
        Objects.requireNonNull(createdAt, "Persistence Invariant Violation: CreatedAt cannot be null.");
        Objects.requireNonNull(expiresAt, "Persistence Invariant Violation: ExpiresAt cannot be null.");
    }

    public static AccessKeyEntity fromDomain(AccessKey key) {
        return new AccessKeyEntity(key.id(), key.name(), key.keyHash(), key.userId(), key.organisationId(), key.createdAt(), key.expiresAt());
    }

    public AccessKey toDomain() {
        return new AccessKey(id, name, keyHash, userId, organisationId, createdAt, expiresAt);
    }
}
