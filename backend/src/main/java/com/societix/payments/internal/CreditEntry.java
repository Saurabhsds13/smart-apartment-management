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
 * Append-only provenance of one credit creation (task 25.2; Req 9.5, 9.7, 9.8): links the amount
 * added to a flat's {@link AccountCredit} to the {@link Receipt} whose overpayment produced it. The
 * full cross-type payment ledger is task 25.3; this child table records where an accumulating
 * balance's money came from without overloading the single {@code account_credits} row.
 */
@Entity
@Immutable
@Table(name = "credit_entries")
public class CreditEntry extends TenantOwnedEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "account_credit_id", nullable = false, updatable = false)
    private UUID accountCreditId;

    @Column(name = "source_receipt_id", nullable = false, updatable = false)
    private UUID sourceReceiptId;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "created_by_user_id", nullable = false, updatable = false)
    private UUID createdByUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Transient
    private boolean fresh = true;

    protected CreditEntry() {
    }

    CreditEntry(UUID societyId, UUID accountCreditId, UUID sourceReceiptId, BigDecimal amount,
            UUID createdByUserId, OffsetDateTime createdAt) {
        super(societyId);
        if (accountCreditId == null || sourceReceiptId == null || amount == null || createdByUserId == null
                || createdAt == null) {
            throw new IllegalArgumentException("A credit entry is incomplete");
        }
        if (amount.signum() <= 0 || !Money.isWholePaisa(amount)) {
            throw new IllegalArgumentException("A credit entry amount is a positive whole number of paisa");
        }
        this.id = Uuids.v7();
        this.accountCreditId = accountCreditId;
        this.sourceReceiptId = sourceReceiptId;
        this.amount = amount.setScale(Money.SCALE);
        this.createdByUserId = createdByUserId;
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

    public UUID getSourceReceiptId() {
        return sourceReceiptId;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public UUID getCreatedByUserId() {
        return createdByUserId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
