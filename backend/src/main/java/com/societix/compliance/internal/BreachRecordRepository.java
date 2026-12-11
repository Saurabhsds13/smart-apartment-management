package com.societix.compliance.internal;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Platform-level repository for breach records; callers pass the society scope explicitly. */
public interface BreachRecordRepository extends JpaRepository<BreachRecord, UUID> {

    @Query("select b from BreachRecord b where b.societyId = :societyId order by b.detectedAt desc")
    List<BreachRecord> findOfSociety(@Param("societyId") UUID societyId);

    @Query("select b from BreachRecord b order by b.detectedAt desc")
    List<BreachRecord> findAllNewestFirst();

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from BreachRecord b where b.societyId = :societyId")
    int deleteAllOf(@Param("societyId") UUID societyId);
}