package com.thinklab.infrastructure.adapter.in.web;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.mongodb.reactivestreams.client.MongoClient;
import com.thinklab.application.usecase.SessionIssuer;
import com.thinklab.domain.model.AccessKey;
import com.thinklab.domain.model.User;
import com.thinklab.domain.model.User.UserRole;
import com.thinklab.domain.model.User.UserStatus;
import com.thinklab.domain.repository.AccessKeyRepository;
import com.thinklab.domain.repository.UserRepository;
import com.thinklab.kit.security.JwtSigner;
import com.thinklab.kit.security.JwtVerifier;
import com.thinklab.kit.security.Role;
import com.thinklab.kit.test.Containers;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpResponse;
import io.micronaut.http.MutableHttpRequest;
import io.micronaut.http.client.HttpClient;
import io.micronaut.http.client.annotation.Client;
import io.micronaut.http.client.exceptions.HttpClientResponseException;
import io.micronaut.test.extensions.junit5.annotation.MicronautTest;
import io.micronaut.test.support.TestPropertyProvider;
import jakarta.inject.Inject;
import org.bson.Document;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The access keys over HTTP, with the token security on and a real MongoDB (ADR-025). */
// packages = "com.thinklab": see UserCreationIT.
@MicronautTest(packages = "com.thinklab", transactional = false)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AccessKeyIT implements TestPropertyProvider {

    private static final String BASE = "/party-authentication/v1";
    private static final String DATABASE = "party_auth_access_key_it";

    @Override
    public Map<String, String> getProperties() {
        return Map.of(
                "mongodb.uri", Containers.mongoUri(DATABASE),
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

    @Inject
    AccessKeyRepository keys;

    @Inject
    MongoClient mongo;

    private final UUID organisation = UUID.randomUUID();

    private User person(UserRole role) {
        User person = User.createNew(UUID.randomUUID(), organisation, "Ada Lovelace", "ada-" + UUID.randomUUID() + "@thinklab.com", role);
        users.create(person).block();
        users.updateStatus(person.getId(), UserStatus.ACTIVE).block();
        return users.findById(person.getId(), organisation).block();
    }

    private String signedIn(User person) {
        return signer.issue(person.getId().toString(), organisation.toString(), Role.valueOf(person.getRole().name()), null);
    }

    private int statusOf(MutableHttpRequest<?> request, String token) {
        if (token != null) {
            request.bearerAuth(token);
        }
        try {
            return client.toBlocking().exchange(request).code();
        } catch (HttpClientResponseException e) {
            return e.getStatus().getCode();
        }
    }

    private Map<?, ?> aKeyOf(User person) {
        HttpResponse<Map> created = client.toBlocking().exchange(newKey().bearerAuth(signedIn(person)), Map.class);
        assertEquals(201, created.code());
        return created.body();
    }

    private static MutableHttpRequest<?> newKey() {
        return HttpRequest.POST(BASE + "/access-key/initiate", Map.of("name", "laptop"));
    }

    private static MutableHttpRequest<?> exchange(Object key) {
        return HttpRequest.POST(BASE + "/token/access-key", Map.of("accessKey", key));
    }

    private String tokenOf(Map<?, ?> key) {
        return (String) client.toBlocking().retrieve(exchange(key.get("accessKey")), Map.class).get("accessToken");
    }

    @Test
    @DisplayName("the token of a key reads in the name of its owner, and every write with it is refused")
    void readsAndNeverWrites() {
        User administrator = person(UserRole.ADMIN);
        String token = tokenOf(aKeyOf(administrator));

        assertEquals(administrator.getId().toString(), verifier.verify(token).subject());
        assertEquals(200, statusOf(HttpRequest.GET(BASE + "/" + administrator.getId() + "/retrieve"), token));
        assertEquals(403, statusOf(newKey(), token));
        assertEquals(403, statusOf(HttpRequest.PUT(BASE + "/" + administrator.getId() + "/control/suspend", Map.of()), token));
        assertEquals(403, statusOf(HttpRequest.DELETE(BASE + "/" + administrator.getId()), token));
    }

    @Test
    @DisplayName("the token of a key is of one organisation")
    void ofOneOrganisation() {
        String token = tokenOf(aKeyOf(person(UserRole.OPERATOR)));

        assertEquals(403, statusOf(HttpRequest.GET(BASE + "/retrieve").header("X-Tenant-Id", UUID.randomUUID().toString()), token));
    }

    @Test
    @DisplayName("a cancelled key is refused, and so is the token it had already yielded")
    void cancelled() {
        User owner = person(UserRole.OPERATOR);
        Map<?, ?> key = aKeyOf(owner);
        String token = tokenOf(key);
        MutableHttpRequest<?> cancel = HttpRequest.PUT(BASE + "/access-key/" + key.get("id") + "/control/revoke", Map.of());
        assertEquals(404, statusOf(HttpRequest.PUT(BASE + "/access-key/" + key.get("id") + "/control/revoke", Map.of()), signedIn(person(UserRole.OPERATOR))));

        assertEquals(204, statusOf(cancel, signedIn(owner)));

        assertEquals(401, statusOf(exchange(key.get("accessKey")), null));
        assertEquals(401, statusOf(HttpRequest.GET(BASE + "/retrieve"), token));
        Map<?, ?>[] listed = client.toBlocking().retrieve(HttpRequest.GET(BASE + "/access-key/retrieve").bearerAuth(signedIn(owner)), Map[].class);
        assertEquals(List.of("REVOKED"), List.of(listed).stream().map(item -> item.get("status")).toList());
    }

    @Test
    @DisplayName("an expired key, an unknown one and the key of a suspended person are refused")
    void ended() {
        User owner = person(UserRole.OPERATOR);
        Instant now = Instant.now();
        keys.create(new AccessKey(UUID.randomUUID(), "old", SessionIssuer.hash("tlk_old"), owner.getId(), organisation, now.minusSeconds(60), now.minusSeconds(1))).block();
        Map<?, ?> key = aKeyOf(owner);
        String token = tokenOf(key);

        assertEquals(401, statusOf(exchange("tlk_old"), null));
        assertEquals(401, statusOf(exchange("tlk_unknown"), null));

        assertEquals(204, statusOf(HttpRequest.PUT(BASE + "/" + owner.getId() + "/control/suspend", Map.of()), signedIn(person(UserRole.ADMIN))));
        assertEquals(401, statusOf(exchange(key.get("accessKey")), null));
        assertEquals(401, statusOf(HttpRequest.GET(BASE + "/retrieve"), token));
        // Signing out everywhere, which the suspension does, cancels the keys too: activating the person again does not bring them back.
        assertEquals(204, statusOf(HttpRequest.PUT(BASE + "/" + owner.getId() + "/control/activate", Map.of()), signedIn(person(UserRole.ADMIN))));
        assertEquals(401, statusOf(exchange(key.get("accessKey")), null));
    }

    @Test
    @DisplayName("a requester has no key")
    void requesters() {
        assertEquals(403, statusOf(newKey(), signedIn(person(UserRole.REQUESTER))));
    }

    @Test
    @DisplayName("the key is neither in the database nor in the log")
    void keptByNobody() {
        Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
        ListAppender<ILoggingEvent> log = new ListAppender<>();
        log.start();
        root.addAppender(log);
        String key;
        try {
            Map<?, ?> created = aKeyOf(person(UserRole.OPERATOR));
            key = (String) created.get("accessKey");
            tokenOf(created);
        } finally {
            root.detachAppender(log);
        }

        assertFalse(log.list.isEmpty());
        assertTrue(log.list.stream().noneMatch(event -> event.getFormattedMessage().contains(key)));
        List<Document> stored = Flux.from(mongo.getDatabase(DATABASE).getCollection("access_keys").find()).collectList().block();
        assertTrue(stored.stream().anyMatch(document -> SessionIssuer.hash(key).equals(document.getString("keyHash"))));
        assertTrue(stored.stream().noneMatch(document -> document.toJson().contains(key)));
    }
}
