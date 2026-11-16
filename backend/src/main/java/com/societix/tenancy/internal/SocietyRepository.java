package com.societix.tenancy.internal;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

/**
 * Spring Data JPA repository for {@link Society} (task 7.1).
 *
 * <p>Lives in {@code tenancy.internal} alongside its entity: it is part of the tenancy module's
 * internal persistence, not its public contract (ArchUnit enforces that only
 * {@code com.societix.tenancy.api} is visible across modules). Provisioning and suspension services
 * built on top of this repository arrive in tasks 32.1/32.2.
 *
 * <p>{@code societies} is the platform-level tenant root and is <strong>not</strong> tenant-owned,
 * so this repository is intentionally <em>not</em> routed through the central tenant-scoping base
 * repository introduced for tenant-owned entities in task 7.3. Standard CRUD from
 * {@link JpaRepository} is the full surface this task requires.
 */
public interface SocietyRepository extends JpaRepository<Society, UUID> {

    /**
     * Counts societies in the given lifecycle {@code status}. A pure aggregate over the
     * platform-level {@code societies} table — it returns a number, never any society's row — used
     * to build platform metrics without exposing per-society data (Req 13.6, 13.7, 1.14).
     *
     * @param status the lifecycle status to count
     * @return the number of societies in that status
     */
    @Query("select count(s) from Society s where s.status = :status")
    long countByStatus(@Param("status") SocietyStatus status);

    /**
     * Returns the ids of every society in the given lifecycle {@code status}. Used by platform-level
     * background jobs (retention, task 35.1) to iterate societies one at a time without loading
     * whole {@code societies} rows. A pure id projection over the tenant-root table.
     *
     * @param status the lifecycle status to select
     * @return the matching societies' ids
     */
    @Query("select s.id from Society s where s.status = :status")
    java.util.List<UUID> findIdsByStatus(@Param("status") SocietyStatus status);
}
