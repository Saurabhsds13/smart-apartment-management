package com.societix.filestorage.internal;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.tenancy.api.TenantScopedRepository;

/** Tenant-scoped repository for file metadata; every query names the society explicitly. */
public interface StoredFileRepository extends TenantScopedRepository<StoredFile, UUID> {

    Optional<StoredFile> findBySocietyIdAndId(UUID societyId, UUID id);

    /** Retention: this Society's still-temporary files created strictly before the cutoff. */
    @Query("select f from StoredFile f where f.societyId = :societyId "
            + "and f.status = 'temporary' and f.createdAt < :cutoff")
    List<StoredFile> findExpiredTemporary(@Param("societyId") UUID societyId,
                                          @Param("cutoff") OffsetDateTime cutoff);
}
