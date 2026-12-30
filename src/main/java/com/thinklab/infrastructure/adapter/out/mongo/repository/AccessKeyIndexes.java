package com.thinklab.infrastructure.adapter.out.mongo.repository;

import com.mongodb.client.model.IndexModel;
import com.thinklab.kit.data.DeclaredIndexes;
import jakarta.inject.Singleton;

import java.util.List;

/** The index of the list, which the kit creates at startup (kit ADR-018). The one of the hash is on the entity. */
@Singleton
public class AccessKeyIndexes implements DeclaredIndexes {

    @Override
    public String collection() {
        return AccessKeyRepositoryAdapter.COLLECTION_NAME;
    }

    @Override
    public List<IndexModel> indexes() {
        return List.of(AccessKeyRepositoryAdapter.NEWEST_FIRST.index("userId"));
    }
}
