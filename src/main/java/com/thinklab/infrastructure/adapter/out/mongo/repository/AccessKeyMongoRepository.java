package com.thinklab.infrastructure.adapter.out.mongo.repository;

import com.thinklab.infrastructure.adapter.out.mongo.entity.AccessKeyEntity;
import io.micronaut.data.mongodb.annotation.MongoRepository;
import io.micronaut.data.repository.reactive.ReactorCrudRepository;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.Collection;
import java.util.UUID;

@MongoRepository
public interface AccessKeyMongoRepository extends ReactorCrudRepository<AccessKeyEntity, UUID> {

    Mono<AccessKeyEntity> findByKeyHash(String keyHash);

    Mono<AccessKeyEntity> findByIdAndOrganisationId(UUID id, UUID organisationId);

    Flux<AccessKeyEntity> findByUserId(UUID userId);

    /** What a part of the list has, which the adapter asks the driver for: in no order. */
    Flux<AccessKeyEntity> findByIdIn(Collection<UUID> ids);
}
