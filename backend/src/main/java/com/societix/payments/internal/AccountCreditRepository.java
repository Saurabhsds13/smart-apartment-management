package com.societix.payments.internal;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.societix.tenancy.api.TenantScopedRepository;

import jakarta.persistence.LockModeType;

/** Tenant-scoped repository for the mutable per-flat account credit balance. */
public interface AccountCreditRepository extends TenantScopedRepository<AccountCredit, UUID> {

    Optional<AccountCredit> findBySocietyIdAndFlatId(UUID societyId, UUID flatId);

    List<AccountCredit> findBySocietyIdAndFlatIdIn(UUID societyId, Collection<UUID> flatIds);

    /**
     * Row-locks a flat's credit balance for a settlement or overpayment write (task 25.2). The lock
     * serializes the two concurrent writers (an overpayment while an allocation runs); the
     * {@code @Version} column surfaces a stale in-memory copy as a conflict.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from AccountCredit c where c.societyId = :societyId and c.flatId = :flatId")
    Optional<AccountCredit> lockBySocietyIdAndFlatId(@Param("societyId") UUID societyId,
            @Param("flatId") UUID flatId);
}
