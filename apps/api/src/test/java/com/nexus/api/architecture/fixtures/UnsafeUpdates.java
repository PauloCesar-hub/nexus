package com.nexus.api.architecture.fixtures;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

/** Annotation carrier only - deliberately NOT a JpaRepository, so Spring Data never registers it. */
public interface UnsafeUpdates {

    @Modifying
    @Query("UPDATE Issue i SET i.title = :title WHERE i.id = :id")
    int renameWithoutVersionCheck(Object id, String title);

    @Modifying
    @Query("UPDATE Issue i SET i.title = :title WHERE i.id = :id AND i.version = :expectedVersion")
    int checksButDoesNotBump(Object id, String title, long expectedVersion);

    @Modifying
    @Query("UPDATE Issue i SET i.title = :title, i.version = i.version + 1 "
            + "WHERE i.id = :id AND i.version = :expectedVersion")
    int safe(Object id, String title, long expectedVersion);
}
