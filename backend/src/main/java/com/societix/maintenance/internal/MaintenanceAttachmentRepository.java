package com.societix.maintenance.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.societix.tenancy.api.TenantScopedRepository;

/** Tenant-scoped repository for maintenance attachments; every query names the society explicitly. */
public interface MaintenanceAttachmentRepository extends TenantScopedRepository<MaintenanceAttachment, UUID> {

    List<MaintenanceAttachment> findBySocietyIdAndRequestIdOrderByCreatedAtAscIdAsc(UUID societyId, UUID requestId);

    Optional<MaintenanceAttachment> findBySocietyIdAndRequestIdAndId(UUID societyId, UUID requestId, UUID id);

    boolean existsBySocietyIdAndRequestIdAndFileId(UUID societyId, UUID requestId, UUID fileId);

    long countBySocietyIdAndRequestId(UUID societyId, UUID requestId);
}
