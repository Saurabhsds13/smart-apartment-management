package com.societix.tenancy.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Read-only lookup of Societies by id for other modules. {@code societies} is the platform-level
 * tenant root (not tenant-owned), so this lookup is not tenant-scoped; callers must only use it for
 * a Society id they obtained server-side (e.g. from the user's own memberships).
 */
public interface SocietyDirectory {

    /** Returns the Society summary, or empty if no such Society exists. */
    Optional<SocietySummary> findById(UUID societyId);

    /**
     * Returns the ids of every active (non-suspended) Society on the platform. Used by platform-level
     * background jobs (e.g. retention, task 35.1) to iterate one society at a time, resolving an
     * explicit single-society scope per execution (Req 1.10). Reads the platform-level
     * {@code societies} root, so it is not tenant-scoped; it returns ids only, never any society's
     * tenant-owned data.
     *
     * @return the active societies' ids (never {@code null}, may be empty)
     */
    List<UUID> findActiveSocietyIds();
}
