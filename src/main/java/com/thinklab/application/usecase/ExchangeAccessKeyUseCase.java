package com.thinklab.application.usecase;

import com.thinklab.application.dto.response.SessionResponse;
import com.thinklab.domain.exception.InvalidCredentialsException;
import com.thinklab.domain.model.AccessKey;
import com.thinklab.domain.repository.AccessKeyRepository;
import com.thinklab.domain.repository.SessionRepository;
import com.thinklab.domain.repository.UserRepository;
import com.thinklab.kit.security.JwtSigner;
import com.thinklab.kit.security.Role;
import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import reactor.core.publisher.Mono;

import java.time.Clock;

/**
 * Behavior Qualifier {@code token/access-key}: exchanges an access key for a short access token in the name of its owner (ADR-025). The token
 * always has the role VIEWER, whatever the role of the owner, so every service refuses a write made with it. A key that is unknown, cancelled or
 * expired, and one whose owner is no longer active or became a requester, are all the same generic 401.
 */
@Singleton
public class ExchangeAccessKeyUseCase {

    private final AccessKeyRepository accessKeys;
    private final SessionRepository sessions;
    private final UserRepository users;
    private final JwtSigner jwtSigner;
    private final Clock clock;

    @Inject
    public ExchangeAccessKeyUseCase(AccessKeyRepository accessKeys, SessionRepository sessions, UserRepository users, JwtSigner jwtSigner) {
        this(accessKeys, sessions, users, jwtSigner, Clock.systemUTC());
    }

    ExchangeAccessKeyUseCase(AccessKeyRepository accessKeys, SessionRepository sessions, UserRepository users, JwtSigner jwtSigner, Clock clock) {
        this.accessKeys = accessKeys;
        this.sessions = sessions;
        this.users = users;
        this.jwtSigner = jwtSigner;
        this.clock = clock;
    }

    public Mono<SessionResponse> execute(String accessKey) {
        return accessKeys.findByKeyHash(SessionIssuer.hash(accessKey))
                .filter(key -> !key.isExpiredAt(clock.instant()))
                .filterWhen(key -> sessions.isSessionRevoked(key.sessionId()).map(revoked -> !revoked))
                .filterWhen(key -> users.findById(key.userId(), key.organisationId()).map(InitiateAccessKeyUseCase::mayRead).defaultIfEmpty(false))
                .map(this::tokenFor)
                .switchIfEmpty(Mono.error(new InvalidCredentialsException()));
    }

    private SessionResponse tokenFor(AccessKey key) {
        String token = jwtSigner.issue(key.userId().toString(), key.organisationId().toString(), Role.VIEWER, key.sessionId());
        return new SessionResponse(token, "Bearer", jwtSigner.ttlSeconds(), null, 0);
    }
}
