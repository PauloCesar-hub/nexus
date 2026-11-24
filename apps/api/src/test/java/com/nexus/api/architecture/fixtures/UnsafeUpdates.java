package com.nexus.api.architecture.fixtures;

import com.nexus.api.shared.infrastructure.persistence.SystemBulkUpdate;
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

    @SystemBulkUpdate(reason = "fixture: system update that DOES bump the version")
    @Modifying
    @Query("UPDATE Issue i SET i.assigneeId = null, i.version = i.version + 1 WHERE i.assigneeId = :userId")
    int systemUnassignSafe(Object userId);

    @SystemBulkUpdate(reason = "fixture: the annotation must not excuse a missing bump")
    @Modifying
    @Query("UPDATE Issue i SET i.assigneeId = null WHERE i.assigneeId = :userId")
    int systemUnassignWithoutBump(Object userId);
}
