package com.thinklab.application.usecase;

import com.thinklab.domain.exception.OperationForbiddenException;
import reactor.core.publisher.Mono;

import java.util.Set;

/**
 * Who may administer users (ADR-024): an ADMIN of the tenant, or a SERVICE (the bootstrap that creates the first
 * administrator, the identity-federation that provisions users). When no role is supplied (security disabled in
 * local development) the check is skipped, as in {@link CaptureCredentialUseCase}.
 */
final class UserAdministration {

    private static final Set<String> ADMINISTRATORS = Set.of("ADMIN", "SERVICE");

    private UserAdministration() {
    }

    /** Completes empty when the caller's role may administer users, or fails with {@link OperationForbiddenException}. */
    static Mono<Void> requireAdministrator(String role) {
        return role == null || ADMINISTRATORS.contains(role)
                ? Mono.empty()
                : Mono.error(new OperationForbiddenException("Only an administrator may create or change users."));
    }
}
