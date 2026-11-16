package com.societix.retention.internal;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for {@link RetentionJobRun} (task 35.1; Req 20.3, 20.5). Platform/operational job
 * metadata, so it uses the standard JPA base class (not tenant-scoped): the retention subsystem
 * records a run per society and may inspect runs across societies.
 */
public interface RetentionJobRunRepository extends JpaRepository<RetentionJobRun, UUID> {

    @Query("select r from RetentionJobRun r where r.societyId = :societyId order by r.createdAt desc")
    List<RetentionJobRun> findBySociety(@Param("societyId") UUID societyId);
}
