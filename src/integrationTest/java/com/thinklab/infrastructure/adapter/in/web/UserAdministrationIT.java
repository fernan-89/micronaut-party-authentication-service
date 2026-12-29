package com.thinklab.infrastructure.adapter.in.web;

import com.thinklab.domain.model.User.UserStatus;
import com.thinklab.domain.repository.UserRepository;
import com.thinklab.infrastructure.adapter.out.mongo.Infrastructure;
import com.thinklab.kit.domain.HashServicePort;
import com.thinklab.kit.hash.HashServiceAdapter;
import com.thinklab.kit.security.JwtSigner;
import com.thinklab.kit.security.JwtVerifier;
import com.thinklab.kit.security.Role;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.test.annotation.MockBean;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.test.support.TestPropertyProvider;
import jakarta.inject.Inject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import reactor.core.publisher.Mono;

import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Who may administer users, over HTTP with the token security on and a real MongoDB: the role comes from the
 * signed token (the kit derives {@code X-Role} from it), never from what the client sends.
 */
// packages = "com.thinklab": see UserCreationIT.
@MicronautTest(packages = "com.thinklab", transactional = false)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class UserAdministrationIT implements TestPropertyProvider {

    private static final String BASE = "/party-authentication/v1";
    private static final String PASSWORD = "a-long-test-password";

    @Override
    public Map<String, String> getProperties() {
        return Map.of(
                "mongodb.uri", Infrastructure.mongoUri("party_auth_administration_it"),
                "thinklab.security.enabled", "true");
    }

    @Inject
    @Client("/")
    HttpClient client;

    @Inject
    JwtSigner signer;

    @Inject
    JwtVerifier verifier;

    @Inject
    UserRepository users;

    /** Stands in for the Hash Token Registry: ids are random UUIDs. */
    @MockBean(HashServiceAdapter.class)
    HashServicePort hashService() {
        return new HashServicePort() {
            @Override
            public Mono<UUID> generateSovereignId(String context) {
                return Mono.just(UUID.randomUUID());
            }

            @Override
            public Mono<String> hashSensitiveData(String rawData) {
                return Mono.just("hashed:" + rawData);
            }
        };
    }

    private final UUID organisation = UUID.randomUUID();

    private String token(Role role) {
        return signer.issue(UUID.randomUUID().toString(), organisation.toString(), role, null);
    }

    /** A service token carries no tenant of its own, so every request names it; for a user it must match the token. */
    private <T> MutableHttpRequest<T> authenticated(MutableHttpRequest<T> request, String token) {
        return request.bearerAuth(token).header("X-Tenant-Id", organisation.toString());
    }

    private int statusOf(MutableHttpRequest<?> request, String token) {
        try {
            return client.toBlocking().exchange(authenticated(request, token)).code();
        } catch (HttpClientResponseException e) {
            return e.getStatus().getCode();
        }
    }

    private static MutableHttpRequest<?> put(UUID id, String qualifier, Map<String, String> body) {
        return HttpRequest.PUT(BASE + "/" + id + "/" + qualifier, body);
    }

    private static Map<String, String> newUser(String email) {
        return Map.of("fullName", "Ada Lovelace", "email", email, "role", "OPERATOR");
    }

    private static String anEmail() {
        return "ada-" + UUID.randomUUID() + "@thinklab.com";
    }

    /** An ACTIVE operator created the way the platform bootstraps its users: by a service. */
    private UUID anActiveOperator(String email) {
        String service = token(Role.SERVICE);
        Map<?, ?> created = client.toBlocking().retrieve(authenticated(HttpRequest.POST(BASE + "/initiate", newUser(email)), service), Map.class);
        UUID id = UUID.fromString((String) created.get("id"));
        assertEquals(204, statusOf(put(id, "control/activate", Map.of()), service));
        return id;
    }

    private Map<?, ?> session(String path, Map<String, String> body) {
        HttpResponse<Map> response = client.toBlocking().exchange(HttpRequest.POST(BASE + path, body), Map.class);
        return response.body();
    }

    private String roleIn(Map<?, ?> session) {
        return verifier.verify((String) session.get("accessToken")).role().name();
    }

    @Test
    @DisplayName("the role of a signed-in user only changes when an administrator changes it")
    void theRoleIsTheAdministratorsDecision() {
        String email = anEmail();
        UUID id = anActiveOperator(email);
        assertEquals(204, statusOf(put(id, "credential/update", Map.of("password", PASSWORD)), token(Role.SERVICE)));
        Map<?, ?> login = session("/session/initiate", Map.of("organisationId", organisation.toString(), "email", email, "password", PASSWORD));
        assertEquals("OPERATOR", roleIn(login));
        Map<String, String> asViewer = Map.of("fullName", "Ada Lovelace", "role", "VIEWER");
        Map<String, String> asAdmin = Map.of("fullName", "Ada Lovelace", "role", "ADMIN");

        int byTheUser = statusOf(put(id, "update", asAdmin), (String) login.get("accessToken"));
        Map<?, ?> refreshed = session("/session/refresh", Map.of("refreshToken", (String) login.get("refreshToken")));

        assertEquals("403 OPERATOR", byTheUser + " " + roleIn(refreshed));

        assertEquals(204, statusOf(put(id, "update", asViewer), token(Role.ADMIN)));
        Map<?, ?> afterTheAdministrator = session("/session/refresh", Map.of("refreshToken", (String) refreshed.get("refreshToken")));
        assertEquals("VIEWER", roleIn(afterTheAdministrator));
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"OPERATOR", "REQUESTER", "VIEWER"})
    @DisplayName("other roles neither create nor change users")
    void otherRolesAreRefused(Role role) {
        String email = anEmail();
        UUID id = anActiveOperator(anEmail());

        assertEquals(403, statusOf(HttpRequest.POST(BASE + "/initiate", newUser(email)), token(role)));
        assertEquals(403, statusOf(put(id, "control/suspend", Map.of()), token(role)));
        assertEquals(403, statusOf(put(id, "control/activate", Map.of()), token(role)));
        assertEquals(403, statusOf(put(id, "control/deactivate", Map.of()), token(role)));

        assertEquals(false, users.existsByOrganisationIdAndEmail(organisation, email).block());
        assertEquals(UserStatus.ACTIVE, users.findById(id, organisation).block().getStatus());
    }

    @ParameterizedTest
    @EnumSource(value = Role.class, names = {"ADMIN", "SERVICE"})
    @DisplayName("an administrator and a service create users and move them through their lifecycle")
    void administratorsAndServicesAreAllowed(Role role) {
        UUID id = anActiveOperator(anEmail());

        assertEquals(201, statusOf(HttpRequest.POST(BASE + "/initiate", newUser(anEmail())), token(role)));
        assertEquals(204, statusOf(put(id, "control/suspend", Map.of()), token(role)));
        assertEquals(204, statusOf(put(id, "control/activate", Map.of()), token(role)));
        assertEquals(204, statusOf(put(id, "control/deactivate", Map.of()), token(role)));
    }
}
