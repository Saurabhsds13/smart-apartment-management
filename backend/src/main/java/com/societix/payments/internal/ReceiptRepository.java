package com.societix.payments.internal;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.tenancy.api.TenantScopedRepository;

/** Tenant-scoped repository for receipts; every query names the society explicitly. */
public interface ReceiptRepository extends TenantScopedRepository<Receipt, UUID> {

    Optional<Receipt> findBySocietyIdAndId(UUID societyId, UUID id);

    /** Case-insensitive duplicate pre-check (Req 9.9, BR3); backed by ux_receipts_society_reference. */
    @Query("select count(r) > 0 from Receipt r where r.societyId = :societyId"
            + " and lower(r.externalReference) = lower(:reference)")
    boolean existsByReference(@Param("societyId") UUID societyId, @Param("reference") String reference);

    Page<Receipt> findBySocietyIdAndReceivedOnBetween(UUID societyId, LocalDate from, LocalDate to, Pageable pageable);

    Page<Receipt> findBySocietyIdAndFlatIdInAndReceivedOnBetween(
            UUID societyId, Collection<UUID> flatIds, LocalDate from, LocalDate to, Pageable pageable);
}
