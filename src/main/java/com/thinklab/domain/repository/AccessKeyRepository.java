package com.thinklab.domain.repository;

import com.thinklab.domain.model.AccessKey;
import com.thinklab.kit.page.Page;
import com.thinklab.kit.page.PageRequest;
import reactor.core.publisher.Mono;

import java.util.UUID;

/** Outbound port: the access keys. Whether one was cancelled is with the revoked sessions ({@link SessionRepository}). */
public interface AccessKeyRepository {

    Mono<AccessKey> create(AccessKey key);

    /** Emits the key, or completes empty when the hash is unknown. */
    Mono<AccessKey> findByKeyHash(String keyHash);

    /** The key within its organisation; one of another organisation is the same as none. */
    Mono<AccessKey> findById(UUID id, UUID organisationId);

    /** One part of the keys of a person, newest first. */
    Mono<Page<AccessKey>> findAllByUserId(UUID userId, UUID organisationId, PageRequest part);
}
