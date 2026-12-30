package com.thinklab.domain.model;

import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

/**
 * A key a person creates so that a program of theirs, such as an assistant, reads the platform in their name (ADR-025). It only reads, and it
 * ends by itself. Only the SHA-256 hash of the key is kept, as with a refresh token. The id is also the session of every token the key yields,
 * so cancelling a key is revoking a session.
 */
public record AccessKey(UUID id, String name, String keyHash, UUID userId, UUID organisationId, Instant createdAt, Instant expiresAt) {

    public static final Duration LIFETIME = Duration.ofDays(90);

    public static AccessKey createNew(String name, String keyHash, User owner, Instant now) {
        return new AccessKey(UUID.randomUUID(), name.trim(), keyHash, owner.getId(), owner.getOrganisationId(), now, now.plus(LIFETIME));
    }

    /** The session of the tokens this key yields. */
    public String sessionId() {
        return id.toString();
    }

    public boolean isExpiredAt(Instant instant) {
        return !expiresAt.isAfter(instant);
    }
}
