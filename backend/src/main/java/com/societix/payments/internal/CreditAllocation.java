package com.societix.payments.internal;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.hibernate.annotations.Immutable;
import org.springframework.data.domain.Persistable;

import com.societix.common.api.Money;
import com.societix.common.api.Uuids;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

/**
 * Append-only record of applying unallocated credit to one invoice (task 25.2; Req 9.6). The same
 * {@code amount} (strictly positive whole paisa) is subtracted from the flat's
 * {@link AccountCredit} balance and from the invoice's outstanding balance in one transaction; the
 * service never lets either drop below zero (BR4). {@code allocatedByUserId} is the acting
 * Accountant (Req 9.10).
 */
@Entity
@Immutable
@Table(name = "credit_allocations")
public class CreditAllocation extends TenantOwnedEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "account_credit_id", nullable = false, updatable = false)
    private UUID accountCreditId;

    @Column(name = "invoice_id", nullable = false, updatable = false)
    private UUID invoiceId;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "allocated_by_user_id", nullable = false, updatable = false)
    private UUID allocatedByUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Transient
    private boolean fresh = true;

    protected CreditAllocation() {
    }

    CreditAllocation(UUID societyId, UUID accountCreditId, UUID invoiceId, BigDecimal amount,
            UUID allocatedByUserId, OffsetDateTime createdAt) {
        super(societyId);
        if (accountCreditId == null || invoiceId == null || amount == null || allocatedByUserId == null
                || createdAt == null) {
            throw new IllegalArgumentException("A credit allocation is incomplete");
        }
        if (amount.signum() <= 0 || !Money.isWholePaisa(amount)) {
            throw new IllegalArgumentException("A credit allocation is a positive whole number of paisa");
        }
        this.id = Uuids.v7();
        this.accountCreditId = accountCreditId;
        this.invoiceId = invoiceId;
        this.amount = amount.setScale(Money.SCALE);
        this.allocatedByUserId = allocatedByUserId;
        this.createdAt = createdAt;
    }

    @PostLoad
    @PostPersist
    void markStored() {
        this.fresh = false;
    }

    @Override
    public UUID getId() {
        return id;
    }

    @Override
    public boolean isNew() {
        return fresh;
    }

    public UUID getAccountCreditId() {
        return accountCreditId;
    }

    public UUID getInvoiceId() {
        return invoiceId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public UUID getAllocatedByUserId() {
        return allocatedByUserId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
