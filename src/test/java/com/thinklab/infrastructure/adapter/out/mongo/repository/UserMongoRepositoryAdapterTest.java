package com.thinklab.infrastructure.adapter.out.mongo.repository;

import com.mongodb.reactivestreams.client.FindPublisher;
import com.mongodb.reactivestreams.client.MongoCollection;
import com.thinklab.domain.exception.UserNotFoundException;
import com.thinklab.domain.model.User;
import com.thinklab.domain.model.User.UserRole;
import com.thinklab.domain.model.User.UserStatus;
import com.thinklab.infrastructure.adapter.out.mongo.entity.UserEntity;
import com.thinklab.kit.data.ServiceDatabase;
import com.thinklab.kit.page.PageRequest;
import org.bson.Document;
import org.bson.conversions.Bson;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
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
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Answers.RETURNS_SELF;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserMongoRepositoryAdapterTest {

    @Mock private UserMongoRepository repository;
    @Mock private ServiceDatabase database;

    private UserMongoRepositoryAdapter adapter;
    private UUID userId;
    private UUID organisationId;
    private UserEntity entity;

    @BeforeEach
    void setUp() {
        adapter = new UserMongoRepositoryAdapter(repository, database);
        userId = UUID.randomUUID();
        organisationId = UUID.randomUUID();
        entity = new UserEntity(userId, organisationId, "Ada Lovelace", "ada@thinklab.com", UserRole.OPERATOR,
                UserStatus.ACTIVE, Instant.parse("2026-01-01T00:00:00Z"), Instant.parse("2026-01-02T00:00:00Z"), 3L);
    }

    @Test
    @DisplayName("the constructor rejects a null collaborator")
    void constructorRejectsNull() {
        assertThrows(NullPointerException.class, () -> new UserMongoRepositoryAdapter(null, database));
        assertThrows(NullPointerException.class, () -> new UserMongoRepositoryAdapter(repository, null));
    }

    @Test
    @DisplayName("create maps the aggregate to an entity, saves it and maps the result back")
    void create() {
        User user = User.createNew(userId, organisationId, "Ada Lovelace", "ada@thinklab.com", UserRole.OPERATOR);
        when(repository.save(any(UserEntity.class))).thenAnswer(inv -> Mono.just(inv.getArgument(0)));

        StepVerifier.create(adapter.create(user))
                .expectNextMatches(saved -> saved.getId().equals(userId) && saved.getStatus() == UserStatus.PENDING)
                .verifyComplete();

        ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
        verify(repository).save(captor.capture());
        assertEquals("ada@thinklab.com", captor.getValue().email());
        assertEquals(null, captor.getValue().version());
    }

    @Test
    @DisplayName("create rejects a null aggregate and propagates a save failure")
    void createFailures() {
        assertThrows(NullPointerException.class, () -> adapter.create(null));

        when(repository.save(any(UserEntity.class))).thenReturn(Mono.error(new IllegalStateException("mongo down")));
        User user = User.createNew(userId, organisationId, "Ada", "ada@thinklab.com", UserRole.VIEWER);

        StepVerifier.create(adapter.create(user)).expectErrorMessage("mongo down").verify();
    }

    @Test
    @DisplayName("findById looks the user up in the caller's organisation only, and maps it, or completes empty")
    void findById() {
        UUID organisationId = UUID.randomUUID();
        when(repository.findByIdAndOrganisationId(userId, organisationId)).thenReturn(Mono.just(entity)).thenReturn(Mono.empty());

        StepVerifier.create(adapter.findById(userId, organisationId))
                .expectNextMatches(user -> user.getId().equals(userId) && user.getStatus() == UserStatus.ACTIVE
                        && user.getRole() == UserRole.OPERATOR)
                .verifyComplete();
        StepVerifier.create(adapter.findById(userId, organisationId)).verifyComplete();
        verify(repository, never()).findById(any(UUID.class));
    }

    @Test
    @DisplayName("findById requires both identifiers")
    void findByIdRequiresIds() {
        assertThrows(NullPointerException.class, () -> adapter.findById(null, UUID.randomUUID()));
        assertThrows(NullPointerException.class, () -> adapter.findById(userId, null));
    }

    /** What the driver answers when it is asked which users the part has. */
    @SuppressWarnings("unchecked")
    private MongoCollection<Document> part(UserEntity... read) {
        MongoCollection<Document> collection = mock(MongoCollection.class);
        FindPublisher<Document> found = mock(FindPublisher.class, RETURNS_SELF);
        doAnswer(call -> {
            Flux.fromArray(read).map(entity -> new Document("_id", entity.id()).append("createdAt", Date.from(entity.createdAt()))).subscribe(call.<Subscriber<Document>>getArgument(0));
            return null;
        }).when(found).subscribe(any());
        when(collection.find(any(Bson.class))).thenReturn(found);
        when(database.collection("users")).thenReturn(collection);
        return collection;
    }

    @Test
    @DisplayName("a part of the list is of the organisation, of one status only when it was asked, and comes in the order it was read")
    void findAll() {
        UserEntity other = new UserEntity(UUID.randomUUID(), organisationId, "Grace Hopper", "grace@thinklab.com", UserRole.VIEWER,
                UserStatus.ACTIVE, Instant.parse("2025-12-01T00:00:00Z"), null, 0L);
        MongoCollection<Document> users = part(entity, other);
        when(repository.findByIdIn(List.of(userId, other.id()))).thenReturn(Flux.just(other, entity));

        List<User> read = adapter.findAllByOrganisationId(organisationId, UserStatus.ACTIVE, PageRequest.first()).block().items();
        adapter.findAllByOrganisationId(organisationId, null, PageRequest.first()).block();

        assertEquals(List.of(userId, other.id()), read.stream().map(User::getId).toList());
        ArgumentCaptor<Bson> filter = ArgumentCaptor.forClass(Bson.class);
        verify(users, times(2)).find(filter.capture());
        assertTrue(filter.getAllValues().get(0).toString().contains(organisationId.toString()) && filter.getAllValues().get(0).toString().contains("ACTIVE"));
        assertTrue(filter.getAllValues().get(1).toString().contains(organisationId.toString()) && !filter.getAllValues().get(1).toString().contains("status"));
    }

    @Test
    @DisplayName("the index of the list is asked for")
    void indexes() {
        UserIndexes declared = new UserIndexes();

        assertEquals("users", declared.collection());
        assertEquals(List.of("organisationId_1_createdAt_-1__id_-1"), declared.indexes().stream().map(index -> index.getOptions().getName()).toList());
    }

    @Test
    @DisplayName("findAllByOrganisationId requires the tenant")
    void findAllRequiresTenant() {
        assertThrows(NullPointerException.class, () -> adapter.findAllByOrganisationId(null, null, PageRequest.first()));
    }

    @Test
    @DisplayName("existsByOrganisationIdAndEmail delegates and defaults an empty result to false")
    void exists() {
        when(repository.existsByOrganisationIdAndEmail(organisationId, "a@b.c")).thenReturn(Mono.just(true));
        when(repository.existsByOrganisationIdAndEmail(organisationId, "z@z.z")).thenReturn(Mono.empty());

        StepVerifier.create(adapter.existsByOrganisationIdAndEmail(organisationId, "a@b.c")).expectNext(true).verifyComplete();
        StepVerifier.create(adapter.existsByOrganisationIdAndEmail(organisationId, "z@z.z")).expectNext(false).verifyComplete();
    }

    @Test
    @DisplayName("existsByOrganisationIdAndEmail requires tenant and email")
    void existsRequiresArguments() {
        assertThrows(NullPointerException.class, () -> adapter.existsByOrganisationIdAndEmail(null, "a@b.c"));
        assertThrows(NullPointerException.class, () -> adapter.existsByOrganisationIdAndEmail(organisationId, null));
    }

    @Test
    @DisplayName("updateBasicInfo rewrites name/role, refreshes updatedAt and keeps status, email and version")
    void updateBasicInfo() {
        when(repository.findById(userId)).thenReturn(Mono.just(entity));
        when(repository.update(any(UserEntity.class))).thenAnswer(inv -> Mono.just(inv.getArgument(0)));

        StepVerifier.create(adapter.updateBasicInfo(userId, "Ada L.", UserRole.ADMIN)).verifyComplete();

        ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
        verify(repository).update(captor.capture());
        UserEntity updated = captor.getValue();
        assertEquals("Ada L.", updated.fullName());
        assertEquals(UserRole.ADMIN, updated.role());
        assertEquals(UserStatus.ACTIVE, updated.status());
        assertEquals("ada@thinklab.com", updated.email());
        assertEquals(3L, updated.version());
        assertTrue(updated.updatedAt().isAfter(entity.updatedAt()));
    }

    @Test
    @DisplayName("updateStatus rewrites only the status and refreshes updatedAt")
    void updateStatus() {
        when(repository.findById(userId)).thenReturn(Mono.just(entity));
        when(repository.update(any(UserEntity.class))).thenAnswer(inv -> Mono.just(inv.getArgument(0)));

        StepVerifier.create(adapter.updateStatus(userId, UserStatus.SUSPENDED)).verifyComplete();

        ArgumentCaptor<UserEntity> captor = ArgumentCaptor.forClass(UserEntity.class);
        verify(repository).update(captor.capture());
        assertEquals(UserStatus.SUSPENDED, captor.getValue().status());
        assertEquals("Ada Lovelace", captor.getValue().fullName());
        assertEquals(UserRole.OPERATOR, captor.getValue().role());
    }

    @Test
    @DisplayName("both updates fail with UserNotFoundException when the user is missing and never write")
    void updatesFailWhenMissing() {
        when(repository.findById(userId)).thenReturn(Mono.empty());

        StepVerifier.create(adapter.updateBasicInfo(userId, "x", UserRole.ADMIN)).expectError(UserNotFoundException.class).verify();
        StepVerifier.create(adapter.updateStatus(userId, UserStatus.SUSPENDED)).expectError(UserNotFoundException.class).verify();

        verify(repository, never()).update(any(UserEntity.class));
    }
}
