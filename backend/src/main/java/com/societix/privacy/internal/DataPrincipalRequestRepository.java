package com.societix.privacy.internal;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

import com.societix.privacy.api.RequestStatus;
import com.societix.privacy.api.RequestType;
import com.societix.tenancy.api.TenantScopedRepository;

/** Tenant-scoped repository for data-principal requests; every query names the society explicitly. */
public interface DataPrincipalRequestRepository extends TenantScopedRepository<DataPrincipalRequest, UUID> {

    Optional<DataPrincipalRequest> findBySocietyIdAndId(UUID societyId, UUID id);

    Page<DataPrincipalRequest> findBySocietyId(UUID societyId, Pageable pageable);

    Page<DataPrincipalRequest> findBySocietyIdAndStatus(UUID societyId, RequestStatus status, Pageable pageable);

    Page<DataPrincipalRequest> findBySocietyIdAndSubjectUserId(UUID societyId, UUID subjectUserId, Pageable pageable);

    List<DataPrincipalRequest> findBySocietyIdAndSubjectUserIdOrderByCreatedAtDesc(UUID societyId, UUID subjectUserId);

    boolean existsBySocietyIdAndSubjectUserIdAndTypeAndStatus(UUID societyId, UUID subjectUserId,
                                                              RequestType type, RequestStatus status);
}