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
 * The part of a {@link Receipt} applied to one invoice (task 25.1; Req 9.1, 9.5). Strictly positive;
 * the service never lets the sum of an invoice's allocations exceed its total (BR4). Append-only.
 */
@Entity
@Immutable
@Table(name = "receipt_allocations")
public class ReceiptAllocation extends TenantOwnedEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "receipt_id", nullable = false, updatable = false)
    private UUID receiptId;

    @Column(name = "invoice_id", nullable = false, updatable = false)
    private UUID invoiceId;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Transient
    private boolean fresh = true;

    protected ReceiptAllocation() {
    }

    ReceiptAllocation(UUID societyId, UUID receiptId, UUID invoiceId, BigDecimal amount, OffsetDateTime createdAt) {
        super(societyId);
        if (receiptId == null || invoiceId == null || amount == null || createdAt == null) {
            throw new IllegalArgumentException("An allocation is incomplete");
        }
        if (amount.signum() <= 0 || !Money.isWholePaisa(amount)) {
            throw new IllegalArgumentException("An allocation is a positive whole number of paisa");
        }
        this.id = Uuids.v7();
        this.receiptId = receiptId;
        this.invoiceId = invoiceId;
        this.amount = amount.setScale(Money.SCALE);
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

    public UUID getReceiptId() {
        return receiptId;
    }

    public UUID getInvoiceId() {
        return invoiceId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
