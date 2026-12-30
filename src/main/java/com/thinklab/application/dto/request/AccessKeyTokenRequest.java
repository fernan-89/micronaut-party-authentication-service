package com.thinklab.application.dto.request;

import io.micronaut.serde.annotation.Serdeable;
import jakarta.validation.constraints.NotBlank;

/** Payload of {@code token/access-key}: the key to exchange. */
@Serdeable
public record AccessKeyTokenRequest(
        @NotBlank(message = "Access key is required")
        String accessKey
) {

    /** A record prints its fields, and this one must never reach a log. */
    @Override
    public String toString() {
        return "AccessKeyTokenRequest[accessKey=***]";
    }
}
