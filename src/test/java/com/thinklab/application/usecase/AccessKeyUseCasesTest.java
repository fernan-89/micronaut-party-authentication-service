package com.thinklab.application.usecase;

import com.thinklab.application.dto.request.AccessKeyTokenRequest;
import com.thinklab.application.dto.response.AccessKeyResponse;
import com.thinklab.application.dto.response.AccessKeyResponse.Status;
import com.thinklab.application.dto.response.CreatedAccessKeyResponse;
import com.thinklab.application.dto.response.SessionResponse;
import com.thinklab.domain.exception.AccessKeyNotFoundException;
import com.thinklab.domain.exception.InvalidCredentialsException;
import com.thinklab.domain.exception.OperationForbiddenException;
import com.thinklab.domain.exception.UserNotFoundException;
import com.thinklab.domain.model.AccessKey;
import com.thinklab.domain.model.User;
import com.thinklab.domain.model.User.UserRole;
import com.thinklab.domain.model.User.UserStatus;
import com.thinklab.domain.repository.AccessKeyRepository;
import com.thinklab.domain.repository.SessionRepository;
import com.thinklab.domain.repository.UserRepository;
import com.thinklab.kit.page.Page;
import com.thinklab.kit.page.PageRequest;
import com.thinklab.kit.security.JwtSigner;
import com.thinklab.kit.security.JwtVerifier;
import com.thinklab.kit.security.KeyProvider;
import com.thinklab.kit.security.LocalKeyStore;
import com.thinklab.kit.security.RevocationList;
import com.thinklab.kit.security.Role;
import com.thinklab.kit.security.SecurityProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccessKeyUseCasesTest {

    private static final Instant NOW = Instant.parse("2026-12-30T21:00:00Z");
    private static final PageRequest PART = PageRequest.of(null, null);

    private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
    private final SecurityProperties properties = new SecurityProperties();
    private final LocalKeyStore keyStore = new LocalKeyStore(properties);
    private final RevocationList revocations = new RevocationList(clock);
    private final AccessKeyRepository keys = mock(AccessKeyRepository.class);
    private final SessionRepository sessions = mock(SessionRepository.class);
    private final UserRepository users = mock(UserRepository.class);
    private final UUID organisation = UUID.randomUUID();
    private final UUID owner = UUID.randomUUID();

    private final InitiateAccessKeyUseCase initiate = new InitiateAccessKeyUseCase(keys, users, clock);
    private final AccessKeyUseCase manage = new AccessKeyUseCase(keys, sessions, new SessionRevoker(sessions, revocations, properties), clock);
    private ExchangeAccessKeyUseCase exchange;

    @BeforeEach
    void setUp() {
        exchange = new ExchangeAccessKeyUseCase(keys, sessions, users, new JwtSigner(properties, keyStore), clock);
        when(keys.create(any())).thenAnswer(call -> Mono.just(call.getArgument(0)));
        when(sessions.isSessionRevoked(anyString())).thenReturn(Mono.just(false));
        when(sessions.revokeSession(anyString(), any())).thenReturn(Mono.empty());
    }

    private User user(UserStatus status, UserRole role) {
        return User.reconstitute(owner, organisation, "Ada", "ada@x.com", role, status, NOW, NOW);
    }

    private AccessKey key(Instant expiresAt) {
        return new AccessKey(UUID.randomUUID(), "laptop", SessionIssuer.hash("tlk_x"), owner, organisation, NOW, expiresAt);
    }

    // ------------------------------------------------------------------------------ creating

    @Test
    @DisplayName("creating a key shows it once, keeps only its hash and gives it 90 days")
    void creates() {
        when(users.findById(owner, organisation)).thenReturn(Mono.just(user(UserStatus.ACTIVE, UserRole.OPERATOR)));

        CreatedAccessKeyResponse first = initiate.execute(organisation, owner, " laptop ").block();
        CreatedAccessKeyResponse second = new InitiateAccessKeyUseCase(keys, users).execute(organisation, owner, "laptop").block();

        ArgumentCaptor<AccessKey> stored = ArgumentCaptor.forClass(AccessKey.class);
        verify(keys, org.mockito.Mockito.times(2)).create(stored.capture());
        AccessKey kept = stored.getAllValues().get(0);
        assertTrue(first.accessKey().matches("tlk_[A-Za-z0-9_-]{43}"));
        assertNotEquals(first.accessKey(), second.accessKey());
        assertEquals("laptop", first.name());
        assertEquals(SessionIssuer.hash(first.accessKey()), kept.keyHash());
        assertFalse(kept.toString().contains(first.accessKey()));
        assertEquals(NOW.plus(Duration.ofDays(90)), first.expiresAt());
        assertEquals(owner, kept.userId());
        assertEquals(organisation, kept.organisationId());
    }

    @Test
    @DisplayName("what carries a key does not print it")
    void doesNotPrintTheKey() {
        assertEquals("AccessKeyTokenRequest[accessKey=***]", new AccessKeyTokenRequest("tlk_secret").toString());
        assertFalse(new CreatedAccessKeyResponse(owner, "laptop", "tlk_secret", NOW, NOW).toString().contains("tlk_secret"));
    }

    @ParameterizedTest
    @CsvSource({"ACTIVE,REQUESTER", "PENDING,OPERATOR", "SUSPENDED,ADMIN", "DEACTIVATED,VIEWER"})
    @DisplayName("a requester, and anyone who is not active, has no key")
    void onlyTheActiveStaff(UserStatus status, UserRole role) {
        when(users.findById(owner, organisation)).thenReturn(Mono.just(user(status, role)));

        StepVerifier.create(initiate.execute(organisation, owner, "laptop")).expectError(OperationForbiddenException.class).verify();
        verify(keys, never()).create(any());
    }

    @Test
    @DisplayName("a person of another organisation is not found")
    void unknownPerson() {
        when(users.findById(owner, organisation)).thenReturn(Mono.empty());

        StepVerifier.create(initiate.execute(organisation, owner, "laptop")).expectError(UserNotFoundException.class).verify();
    }

    // ------------------------------------------------------------------------------ exchanging

    @ParameterizedTest
    @EnumSource(value = UserRole.class, names = {"ADMIN", "OPERATOR", "VIEWER"})
    @DisplayName("a key yields a token of its owner that only reads, whatever the role of the owner")
    void exchangesForReadOnly(UserRole role) {
        AccessKey key = key(NOW.plusSeconds(1));
        when(keys.findByKeyHash(SessionIssuer.hash("tlk_x"))).thenReturn(Mono.just(key));
        when(users.findById(owner, organisation)).thenReturn(Mono.just(user(UserStatus.ACTIVE, role)));

        SessionResponse session = exchange.execute("tlk_x").block();

        var principal = new JwtVerifier(properties, new KeyProvider(properties, keyStore), revocations).verify(session.accessToken());
        assertEquals(Role.VIEWER, principal.role());
        assertEquals(owner.toString(), principal.subject());
        assertEquals(organisation.toString(), principal.tenantId());
        assertEquals(key.id().toString(), principal.sessionId());
        assertEquals(600, session.expiresIn());
        assertNull(session.refreshToken());
    }

    private void refused() {
        StepVerifier.create(exchange.execute("tlk_x")).expectErrorSatisfies(error -> {
            assertEquals(InvalidCredentialsException.class, error.getClass());
            assertEquals("Invalid credentials.", error.getMessage());
        }).verify();
    }

    @Test
    @DisplayName("an unknown, an expired and a cancelled key are the same refusal")
    void refusesTheKey() {
        when(users.findById(owner, organisation)).thenReturn(Mono.just(user(UserStatus.ACTIVE, UserRole.ADMIN)));
        when(keys.findByKeyHash(anyString())).thenReturn(Mono.empty());
        refused();
        when(keys.findByKeyHash(anyString())).thenReturn(Mono.just(key(NOW)));
        refused();
        AccessKey cancelled = key(NOW.plusSeconds(60));
        when(keys.findByKeyHash(anyString())).thenReturn(Mono.just(cancelled));
        when(sessions.isSessionRevoked(cancelled.sessionId())).thenReturn(Mono.just(true));
        refused();
    }

    @Test
    @DisplayName("a key stops with its owner: suspended, turned into a requester or gone")
    void refusesTheOwner() {
        when(keys.findByKeyHash(anyString())).thenReturn(Mono.just(key(NOW.plusSeconds(60))));
        when(users.findById(owner, organisation))
                .thenReturn(Mono.just(user(UserStatus.SUSPENDED, UserRole.ADMIN)))
                .thenReturn(Mono.just(user(UserStatus.ACTIVE, UserRole.REQUESTER)))
                .thenReturn(Mono.empty());
        refused();
        refused();
        refused();
    }

    @Test
    @DisplayName("the public constructor uses the time of now")
    void exchangesNow() {
        when(keys.findByKeyHash(anyString())).thenReturn(Mono.just(key(Instant.now().minusSeconds(1))));
        ExchangeAccessKeyUseCase real = new ExchangeAccessKeyUseCase(keys, sessions, users, new JwtSigner(properties, keyStore));

        StepVerifier.create(real.execute("tlk_x")).expectError(InvalidCredentialsException.class).verify();
    }

    // ------------------------------------------------------------------------------ reading and cancelling

    @Test
    @DisplayName("the list says which keys work, which ended and which were cancelled")
    void lists() {
        AccessKey active = key(NOW.plusSeconds(60));
        AccessKey expired = key(NOW);
        AccessKey revoked = key(NOW.plusSeconds(60));
        when(keys.findAllByUserId(owner, organisation, PART)).thenReturn(Mono.just(new Page<>(List.of(active, expired, revoked), "next")));
        when(sessions.findRevokedAmong(List.of(active.sessionId(), expired.sessionId(), revoked.sessionId()))).thenReturn(Flux.just(revoked.sessionId()));

        Page<AccessKeyResponse> page = manage.retrieveAll(organisation, owner.toString(), "OPERATOR", null, PART).block();

        assertEquals(List.of(Status.ACTIVE, Status.EXPIRED, Status.REVOKED), page.items().stream().map(AccessKeyResponse::status).toList());
        assertEquals("next", page.next());
    }

    @Test
    @DisplayName("only an administrator, or a service, lists the keys of somebody else")
    void listsOfOthers() {
        when(keys.findAllByUserId(owner, organisation, PART)).thenReturn(Mono.just(new Page<>(List.of(), null)));
        when(sessions.findRevokedAmong(List.of())).thenReturn(Flux.empty());
        String other = UUID.randomUUID().toString();

        StepVerifier.create(manage.retrieveAll(organisation, other, "OPERATOR", owner, PART)).expectError(OperationForbiddenException.class).verify();
        for (String role : new String[] {"ADMIN", "SERVICE", null}) {
            StepVerifier.create(manage.retrieveAll(organisation, other, role, owner, PART)).expectNextCount(1).verifyComplete();
        }
    }

    @Test
    @DisplayName("the owner reads and cancels a key, and what it already yielded stops with it")
    void revokes() {
        AccessKey key = key(NOW.plusSeconds(60));
        when(keys.findById(key.id(), organisation)).thenReturn(Mono.just(key));

        assertEquals(Status.ACTIVE, manage.retrieve(key.id(), organisation, owner.toString(), "OPERATOR").block().status());
        StepVerifier.create(manage.revoke(key.id(), organisation, owner.toString(), "OPERATOR")).verifyComplete();

        verify(sessions).revokeSession(org.mockito.ArgumentMatchers.eq(key.sessionId()), any());
        assertTrue(revocations.isRevoked(key.sessionId()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"OPERATOR", "VIEWER", "REQUESTER"})
    @DisplayName("a key of another person does not exist for whoever is not an administrator")
    void ofAnotherPerson(String role) {
        AccessKey key = key(NOW.plusSeconds(60));
        when(keys.findById(key.id(), organisation)).thenReturn(Mono.just(key));
        String other = UUID.randomUUID().toString();

        StepVerifier.create(manage.retrieve(key.id(), organisation, other, role)).expectError(AccessKeyNotFoundException.class).verify();
        StepVerifier.create(manage.revoke(key.id(), organisation, other, role)).expectError(AccessKeyNotFoundException.class).verify();
        verify(sessions, never()).revokeSession(any(), any());
    }

    @Test
    @DisplayName("an administrator cancels the key of anyone in the organisation; one of another organisation is not found")
    void administrators() {
        AccessKey key = key(NOW.plusSeconds(60));
        when(keys.findById(key.id(), organisation)).thenReturn(Mono.just(key));
        UUID elsewhere = UUID.randomUUID();
        when(keys.findById(key.id(), elsewhere)).thenReturn(Mono.empty());
        AccessKeyUseCase real = new AccessKeyUseCase(keys, sessions, new SessionRevoker(sessions, revocations, properties));

        StepVerifier.create(real.revoke(key.id(), organisation, "admin", "ADMIN")).verifyComplete();
        StepVerifier.create(real.revoke(key.id(), elsewhere, "admin", "ADMIN")).expectError(AccessKeyNotFoundException.class).verify();
    }
}
