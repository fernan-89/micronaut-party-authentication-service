package com.thinklab.infrastructure.adapter.out.mongo.repository;

import com.mongodb.client.model.IndexModel;
import com.thinklab.infrastructure.adapter.out.mongo.entity.UserEntity;
import com.thinklab.kit.data.DeclaredIndexes;
import jakarta.inject.Singleton;

import java.util.List;

/** The index of the list, which the kit creates at startup (kit ADR-018). The others are on {@link UserEntity}. */
@Singleton
public class UserIndexes implements DeclaredIndexes {

    @Override
    public String collection() {
        return UserMongoRepositoryAdapter.COLLECTION_NAME;
    }

    @Override
    public List<IndexModel> indexes() {
        return List.of(UserMongoRepositoryAdapter.NEWEST_FIRST.index("organisationId"));
    }
}
