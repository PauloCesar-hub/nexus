package com.nexus.api.issue.infrastructure.persistence;

import com.nexus.api.issue.domain.model.IssueComment;
import java.time.Instant;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CommentJpaRepository extends JpaRepository<IssueComment, UUID> {

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("UPDATE IssueComment c SET c.body = :body, c.updatedAt = :now, c.version = c.version + 1 "
            + "WHERE c.id = :id AND c.version = :expectedVersion")
    int updateBodyIfVersionMatches(@Param("id") UUID id, @Param("body") String body,
                                   @Param("expectedVersion") long expectedVersion, @Param("now") Instant now);
}
