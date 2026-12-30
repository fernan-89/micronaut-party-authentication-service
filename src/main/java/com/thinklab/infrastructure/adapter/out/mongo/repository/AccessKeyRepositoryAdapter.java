package com.thinklab.infrastructure.adapter.out.mongo.repository;

import com.mongodb.client.model.Filters;
import com.thinklab.domain.model.AccessKey;
import com.thinklab.domain.repository.AccessKeyRepository;
import com.thinklab.infrastructure.adapter.out.mongo.entity.AccessKeyEntity;
import com.thinklab.kit.data.ListOrder;
import com.thinklab.kit.data.MongoPages;
import com.thinklab.kit.data.ServiceDatabase;
import com.thinklab.kit.page.Page;
import com.thinklab.kit.page.PageRequest;
import jakarta.inject.Singleton;
import org.bson.Document;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Mongo adapter for the access keys. */
@Singleton
public class AccessKeyRepositoryAdapter implements AccessKeyRepository {

    static final String COLLECTION_NAME = "access_keys";
    static final ListOrder<Document> NEWEST_FIRST = ListOrder.newestFirst("createdAt");

    private final AccessKeyMongoRepository repository;
    private final ServiceDatabase database;

    public AccessKeyRepositoryAdapter(AccessKeyMongoRepository repository, ServiceDatabase database) {
        this.repository = repository;
        this.database = database;
    }

    @Override
    public Mono<AccessKey> create(AccessKey key) {
        return repository.save(AccessKeyEntity.fromDomain(key)).map(AccessKeyEntity::toDomain);
    }

    @Override
    public Mono<AccessKey> findByKeyHash(String keyHash) {
        return repository.findByKeyHash(keyHash).map(AccessKeyEntity::toDomain);
    }

    @Override
    public Mono<AccessKey> findById(UUID id, UUID organisationId) {
        return repository.findByIdAndOrganisationId(id, organisationId).map(AccessKeyEntity::toDomain);
    }

    @Override
    public Mono<Page<AccessKey>> findAllByUserId(UUID userId, UUID organisationId, PageRequest part) {
        return MongoPages.readMapped(database.collection(COLLECTION_NAME), Filters.and(Filters.eq("userId", userId), Filters.eq("organisationId", organisationId)),
                NEWEST_FIRST, part, repository::findByIdIn, AccessKeyEntity::id).map(page -> page.map(AccessKeyEntity::toDomain));
    }
}
