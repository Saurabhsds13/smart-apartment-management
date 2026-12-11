package com.societix.compliance.internal;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/** Platform-level repository for processor records; callers pass the society scope explicitly. */
public interface ProcessorRecordRepository extends JpaRepository<ProcessorRecord, UUID> {

    @Query("select p from ProcessorRecord p where p.societyId = :societyId order by p.createdAt desc")
    List<ProcessorRecord> findOfSociety(@Param("societyId") UUID societyId);

    @Query("select p from ProcessorRecord p order by p.createdAt desc")
    List<ProcessorRecord> findAllNewestFirst();

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("delete from ProcessorRecord p where p.societyId = :societyId")
    int deleteAllOf(@Param("societyId") UUID societyId);
}