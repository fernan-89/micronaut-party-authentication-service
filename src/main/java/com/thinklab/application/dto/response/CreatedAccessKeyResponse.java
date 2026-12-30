package com.thinklab.application.dto.response;

import io.micronaut.serde.annotation.Serdeable;

import java.time.Instant;
import java.util.UUID;

/** The answer that creates an access key: the only time the key itself is shown. */
@Serdeable
public record CreatedAccessKeyResponse(UUID id, String name, String accessKey, Instant createdAt, Instant expiresAt) {

    /** A record prints its fields, and this one must never reach a log. */
    @Override
    public String toString() {
        return "CreatedAccessKeyResponse[id=" + id + ", accessKey=***]";
    }
}
