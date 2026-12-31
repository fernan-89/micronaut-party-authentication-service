package com.thinklab.application.usecase;

import com.thinklab.application.dto.response.AccessKeyResponse;
import com.thinklab.application.dto.response.AccessKeyResponse.Status;
import com.thinklab.domain.exception.AccessKeyNotFoundException;
import com.thinklab.domain.exception.OperationForbiddenException;
import com.thinklab.domain.model.AccessKey;
import com.thinklab.domain.repository.AccessKeyRepository;
import com.thinklab.domain.repository.SessionRepository;
import com.thinklab.kit.page.Page;
import com.thinklab.kit.page.PageRequest;
import io.micronaut.core.annotation.Nullable;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import reactor.core.publisher.Mono;

import java.time.Clock;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Behavior Qualifiers {@code access-key/retrieve} and {@code access-key/control/revoke} (ADR-025). A person sees and cancels their own keys. An
 * administrator, or a service, does it for anyone in the organisation, because a key that leaked has to be stopped without waiting for its owner.
 * For everybody else a key of another person does not exist.
 */
@Singleton
public class AccessKeyUseCase {

    private static final Set<String> ADMINISTRATORS = Set.of("ADMIN", "SERVICE");

    private final AccessKeyRepository accessKeys;
    private final SessionRepository sessions;
    private final SessionRevoker sessionRevoker;
    private final Clock clock;

    @Inject
    public AccessKeyUseCase(AccessKeyRepository accessKeys, SessionRepository sessions, SessionRevoker sessionRevoker) {
        this(accessKeys, sessions, sessionRevoker, Clock.systemUTC());
    }

    AccessKeyUseCase(AccessKeyRepository accessKeys, SessionRepository sessions, SessionRevoker sessionRevoker, Clock clock) {
        this.accessKeys = accessKeys;
        this.sessions = sessions;
        this.sessionRevoker = sessionRevoker;
        this.clock = clock;
    }

    /** The keys of {@code userId}, or of the caller when it is not given. */
    public Mono<Page<AccessKeyResponse>> retrieveAll(UUID organisationId, String executor, @Nullable String role, @Nullable UUID userId, PageRequest part) {
        UUID owner = userId != null ? userId : UUID.fromString(executor);
        if (!isOf(owner, executor, role)) {
            return Mono.error(new OperationForbiddenException("Only an administrator may see the access keys of another person."));
        }
        return accessKeys.findAllByUserId(owner, organisationId, part).flatMap(page -> {
            List<String> ids = page.items().stream().map(AccessKey::sessionId).toList();
            return sessions.findRevokedAmong(ids).collect(Collectors.toSet())
                    .map(revoked -> page.map(key -> toResponse(key, revoked.contains(key.sessionId()))));
        });
    }

    public Mono<AccessKeyResponse> retrieve(UUID id, UUID organisationId, String executor, @Nullable String role) {
        return find(id, organisationId, executor, role)
                .flatMap(key -> sessions.isSessionRevoked(key.sessionId()).map(revoked -> toResponse(key, revoked)));
    }

    /** Cancels the key, and with it the tokens it already yielded. Cancelling twice is the same as once. */
    public Mono<Void> revoke(UUID id, UUID organisationId, String executor, @Nullable String role) {
        return find(id, organisationId, executor, role).flatMap(key -> sessionRevoker.revoke(key.sessionId()));
    }

    private Mono<AccessKey> find(UUID id, UUID organisationId, String executor, String role) {
        return accessKeys.findById(id, organisationId)
                .filter(key -> isOf(key.userId(), executor, role))
                .switchIfEmpty(Mono.error(new AccessKeyNotFoundException(id)));
    }

    /** With the security off there is no role, and the check is skipped, as in {@link CaptureCredentialUseCase}. */
    private static boolean isOf(UUID owner, String executor, String role) {
        return role == null || ADMINISTRATORS.contains(role) || owner.toString().equals(executor);
    }

    private AccessKeyResponse toResponse(AccessKey key, boolean revoked) {
        Status status = revoked ? Status.REVOKED : key.isExpiredAt(clock.instant()) ? Status.EXPIRED : Status.ACTIVE;
        return new AccessKeyResponse(key.id(), key.userId(), key.name(), status, key.createdAt(), key.expiresAt());
    }
}
