package com.societix.privacy.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.societix.privacy.api.ProcessingPurpose;
import com.societix.tenancy.api.TenantScopedRepository;

/** Tenant-scoped repository for consent records; every query names the society explicitly. */
public interface ConsentRecordRepository extends TenantScopedRepository<ConsentRecord, UUID> {

    Optional<ConsentRecord> findBySocietyIdAndUserIdAndPurpose(UUID societyId, UUID userId,
                                                               ProcessingPurpose purpose);

    List<ConsentRecord> findBySocietyIdAndUserIdOrderByPurpose(UUID societyId, UUID userId);
}