package com.societix.retention.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Repository for {@link RetentionPolicy} (task 35.1). A platform/operational table, so it uses the
 * standard JPA base class (not the tenant-scoped one): it must read the null-society platform
 * default and resolve per-society overrides across societies within the retention subsystem.
 */
public interface RetentionPolicyRepository extends JpaRepository<RetentionPolicy, UUID> {

    /** The per-society override for a category, if one is configured. */
    @Query("select p from RetentionPolicy p where p.societyId = :societyId and p.category = :category")
    Optional<RetentionPolicy> findOverride(@Param("societyId") UUID societyId,
                                           @Param("category") String category);

    /** The platform-default (null society) policy for a category, if one exists. */
    @Query("select p from RetentionPolicy p where p.societyId is null and p.category = :category")
    Optional<RetentionPolicy> findPlatformDefault(@Param("category") String category);

    /** All platform-default rows (null society), for inspection/tests. */
    @Query("select p from RetentionPolicy p where p.societyId is null")
    List<RetentionPolicy> findAllPlatformDefaults();
}
