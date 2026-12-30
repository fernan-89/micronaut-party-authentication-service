package com.thinklab.application.usecase;

import com.thinklab.application.dto.response.CreatedAccessKeyResponse;
import com.thinklab.domain.exception.OperationForbiddenException;
import com.thinklab.domain.exception.UserNotFoundException;
import com.thinklab.domain.model.AccessKey;
import com.thinklab.domain.model.User;
import com.thinklab.domain.model.User.UserRole;
import com.thinklab.domain.model.User.UserStatus;
import com.thinklab.domain.repository.AccessKeyRepository;
import com.thinklab.domain.repository.UserRepository;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import reactor.core.publisher.Mono;

import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.UUID;

/**
 * Behavior Qualifier {@code access-key/initiate}: a person creates a key of their own (ADR-025). Nobody creates one for somebody else, not even
 * an administrator, because whoever creates it sees it. A requester does not have one: the key reads what the staff reads.
 */
@Singleton
public class InitiateAccessKeyUseCase {

    /** Tells a person, and a tool that looks for leaked secrets, what the text is. */
    static final String PREFIX = "tlk_";

    private final AccessKeyRepository accessKeys;
    private final UserRepository users;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    @Inject
    public InitiateAccessKeyUseCase(AccessKeyRepository accessKeys, UserRepository users) {
        this(accessKeys, users, Clock.systemUTC());
    }

    InitiateAccessKeyUseCase(AccessKeyRepository accessKeys, UserRepository users, Clock clock) {
        this.accessKeys = accessKeys;
        this.users = users;
        this.clock = clock;
    }

    public Mono<CreatedAccessKeyResponse> execute(UUID organisationId, UUID userId, String name) {
        return users.findById(userId, organisationId)
                .switchIfEmpty(Mono.error(new UserNotFoundException(userId)))
                .flatMap(user -> mayRead(user)
                        ? create(user, name)
                        : Mono.error(new OperationForbiddenException("Only an active member of the staff may have an access key.")));
    }

    /** Whether a key of this person may read, asked when it is created and each time it is used. */
    static boolean mayRead(User user) {
        return user.getStatus() == UserStatus.ACTIVE && user.getRole() != UserRole.REQUESTER;
    }

    private Mono<CreatedAccessKeyResponse> create(User user, String name) {
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        String key = PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        return accessKeys.create(AccessKey.createNew(name, SessionIssuer.hash(key), user, clock.instant()))
                .map(saved -> new CreatedAccessKeyResponse(saved.id(), saved.name(), key, saved.createdAt(), saved.expiresAt()));
    }
}
