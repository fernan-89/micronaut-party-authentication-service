package com.thinklab.application.dto.response;

import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.UUID;

/** An access key as read: everything but the key itself, which nobody can read again. */
@Serdeable
public record AccessKeyResponse(UUID id, UUID userId, String name, Status status, Instant createdAt, Instant expiresAt) {

    public enum Status { ACTIVE, EXPIRED, REVOKED }
}
