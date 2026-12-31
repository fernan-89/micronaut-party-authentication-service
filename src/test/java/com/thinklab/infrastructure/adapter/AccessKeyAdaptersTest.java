package com.thinklab.infrastructure.adapter;

import com.thinklab.application.dto.request.AccessKeyTokenRequest;
import com.thinklab.application.dto.request.InitiateAccessKeyRequest;
import com.thinklab.application.dto.response.AccessKeyResponse;
import com.thinklab.application.dto.response.CreatedAccessKeyResponse;
import com.thinklab.application.dto.response.SessionResponse;
import com.thinklab.application.usecase.AccessKeyUseCase;
import com.thinklab.application.usecase.ExchangeAccessKeyUseCase;
import com.thinklab.application.usecase.InitiateAccessKeyUseCase;
import com.thinklab.domain.model.AccessKey;
import com.thinklab.infrastructure.adapter.in.web.AccessKeyController;
import com.thinklab.infrastructure.adapter.out.mongo.entity.AccessKeyEntity;
import com.thinklab.infrastructure.adapter.out.mongo.repository.AccessKeyIndexes;
import com.thinklab.infrastructure.adapter.out.mongo.repository.AccessKeyMongoRepository;
import com.thinklab.infrastructure.adapter.out.mongo.repository.AccessKeyRepositoryAdapter;
import com.thinklab.kit.data.ServiceDatabase;
import com.thinklab.kit.page.Page;
import com.thinklab.kit.page.PageRequest;
import com.mongodb.client.model.Filters;
import com.mongodb.reactivestreams.client.FindPublisher;
import com.mongodb.reactivestreams.client.MongoCollection;
import io.micronaut.http.HttpRequest;
import io.micronaut.http.HttpStatus;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.reactivestreams.Subscriber;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;

import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AccessKeyAdaptersTest {

    private static final UUID ID = UUID.randomUUID();
    private static final UUID ORGANISATION = UUID.randomUUID();
    private static final UUID OWNER = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-30T21:00:00Z");
    private static final AccessKey KEY = new AccessKey(ID, "laptop", "hash", OWNER, ORGANISATION, NOW, NOW.plusSeconds(60));

    // ------------------------------------------------------------------------------ persistence

    private final AccessKeyMongoRepository repository = mock(AccessKeyMongoRepository.class);
    private final ServiceDatabase database = mock(ServiceDatabase.class);
    private final AccessKeyRepositoryAdapter adapter = new AccessKeyRepositoryAdapter(repository, database);

    @Test
    @DisplayName("the entity rejects null fields and maps to and from the domain")
    void entity() {
        assertEquals(KEY, AccessKeyEntity.fromDomain(KEY).toDomain());
        assertThrows(NullPointerException.class, () -> new AccessKeyEntity(null, "n", "h", OWNER, ORGANISATION, NOW, NOW));
        assertThrows(NullPointerException.class, () -> new AccessKeyEntity(ID, null, "h", OWNER, ORGANISATION, NOW, NOW));
        assertThrows(NullPointerException.class, () -> new AccessKeyEntity(ID, "n", null, OWNER, ORGANISATION, NOW, NOW));
        assertThrows(NullPointerException.class, () -> new AccessKeyEntity(ID, "n", "h", null, ORGANISATION, NOW, NOW));
        assertThrows(NullPointerException.class, () -> new AccessKeyEntity(ID, "n", "h", OWNER, null, NOW, NOW));
        assertThrows(NullPointerException.class, () -> new AccessKeyEntity(ID, "n", "h", OWNER, ORGANISATION, null, NOW));
        assertThrows(NullPointerException.class, () -> new AccessKeyEntity(ID, "n", "h", OWNER, ORGANISATION, NOW, null));
    }

    @Test
    @DisplayName("keys are saved, found by their hash and found by id within the organisation")
    void savesAndFinds() {
        when(repository.save(any(AccessKeyEntity.class))).thenAnswer(call -> Mono.just(call.getArgument(0)));
        when(repository.findByKeyHash("hash")).thenReturn(Mono.just(AccessKeyEntity.fromDomain(KEY)));
        when(repository.findByIdAndOrganisationId(ID, ORGANISATION)).thenReturn(Mono.just(AccessKeyEntity.fromDomain(KEY)));

        StepVerifier.create(adapter.create(KEY)).expectNext(KEY).verifyComplete();
        StepVerifier.create(adapter.findByKeyHash("hash")).expectNext(KEY).verifyComplete();
        StepVerifier.create(adapter.findById(ID, ORGANISATION)).expectNext(KEY).verifyComplete();
        assertEquals("access_keys", new AccessKeyIndexes().collection());
        assertEquals(1, new AccessKeyIndexes().indexes().size());
    }

    @Test
    @SuppressWarnings("unchecked")
    @DisplayName("the list has the keys of the person in the organisation, in the order of the page")
    void lists() {
        MongoCollection<Document> collection = mock(MongoCollection.class);
        FindPublisher<Document> found = mock(FindPublisher.class, org.mockito.Answers.RETURNS_SELF);
        AccessKey older = new AccessKey(UUID.randomUUID(), "old", "hash-2", OWNER, ORGANISATION, NOW.minusSeconds(1), NOW);
        doAnswer(call -> {
            Flux.just(KEY, older).map(key -> new Document("_id", key.id()).append("createdAt", Date.from(key.createdAt()))).subscribe((Subscriber<Document>) call.getArgument(0));
            return null;
        }).when(found).subscribe(any());
        when(database.collection("access_keys")).thenReturn(collection);
        when(collection.find(any(Bson.class))).thenReturn(found);
        when(repository.findByIdIn(List.of(ID, older.id()))).thenReturn(Flux.just(AccessKeyEntity.fromDomain(older), AccessKeyEntity.fromDomain(KEY)));

        assertEquals(List.of(KEY, older), adapter.findAllByUserId(OWNER, ORGANISATION, PageRequest.first()).block().items());

        org.mockito.ArgumentCaptor<Bson> filter = org.mockito.ArgumentCaptor.forClass(Bson.class);
        verify(collection).find(filter.capture());
        assertEquals(Filters.and(Filters.eq("userId", OWNER), Filters.eq("organisationId", ORGANISATION)), filter.getValue());
    }

    // ------------------------------------------------------------------------------ controller

    private final InitiateAccessKeyUseCase initiate = mock(InitiateAccessKeyUseCase.class);
    private final AccessKeyUseCase manage = mock(AccessKeyUseCase.class);
    private final ExchangeAccessKeyUseCase exchange = mock(ExchangeAccessKeyUseCase.class);
    private final AccessKeyController controller = new AccessKeyController(initiate, manage, exchange);

    @Test
    @DisplayName("the answers that carry a key or a token are not to be stored by anyone on the way")
    void answersWithASecret() {
        when(initiate.execute(ORGANISATION, OWNER, "laptop")).thenReturn(Mono.just(new CreatedAccessKeyResponse(ID, "laptop", "tlk_x", NOW, NOW)));
        when(exchange.execute("tlk_x")).thenReturn(Mono.just(new SessionResponse("t", "Bearer", 600, null, 0)));

        StepVerifier.create(controller.initiate(ORGANISATION.toString(), OWNER.toString(), new InitiateAccessKeyRequest("laptop"))).assertNext(response -> {
            assertEquals(HttpStatus.CREATED, response.getStatus());
            assertEquals("no-store", response.getHeaders().get("Cache-Control"));
            assertEquals("tlk_x", response.body().accessKey());
        }).verifyComplete();
        StepVerifier.create(controller.token(new AccessKeyTokenRequest("tlk_x"))).assertNext(response -> {
            assertEquals("no-store", response.getHeaders().get("Cache-Control"));
            assertEquals("t", response.body().accessToken());
        }).verifyComplete();
    }

    @Test
    @DisplayName("a caller that is not a person of the platform cannot have a key")
    void malformedExecutor() {
        StepVerifier.create(controller.initiate(ORGANISATION.toString(), "bootstrap", new InitiateAccessKeyRequest("laptop")))
                .expectError(IllegalArgumentException.class).verify();
    }

    @Test
    @DisplayName("reading, listing and cancelling pass who asks, and with which role")
    void readsAndCancels() {
        AccessKeyResponse key = new AccessKeyResponse(ID, OWNER, "laptop", AccessKeyResponse.Status.ACTIVE, NOW, NOW);
        when(manage.retrieve(ID, ORGANISATION, "me", "ADMIN")).thenReturn(Mono.just(key));
        when(manage.retrieveAll(eq(ORGANISATION), eq("me"), eq("ADMIN"), eq(OWNER), any(PageRequest.class))).thenReturn(Mono.just(new Page<>(List.of(key), null)));
        when(manage.revoke(ID, ORGANISATION, "me", "ADMIN")).thenReturn(Mono.empty());

        StepVerifier.create(controller.retrieveById(ID, ORGANISATION.toString(), "me", "ADMIN")).assertNext(r -> assertEquals(key, r.body())).verifyComplete();
        StepVerifier.create(controller.retrieveAll(HttpRequest.GET("/x"), ORGANISATION.toString(), "me", "ADMIN", OWNER, 1, null))
                .assertNext(r -> assertEquals(List.of(key), r.body())).verifyComplete();
        StepVerifier.create(controller.revoke(ID, ORGANISATION.toString(), "me", "ADMIN")).assertNext(r -> assertEquals(HttpStatus.NO_CONTENT, r.getStatus())).verifyComplete();
    }
}
