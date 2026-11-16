package com.societix.payments.internal;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

import org.hibernate.annotations.Immutable;
import org.springframework.data.domain.Persistable;

import com.societix.common.api.Money;
import com.societix.common.api.Uuids;
import com.societix.payments.api.PaymentMethod;
import com.societix.payments.api.PaymentVerification;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

/**
 * The money received for a {@link Receipt} (task 25.1; design RECEIPTS ||--o{ PAYMENTS). Always a
 * MANUAL entry: {@link #getVerification()} is constant {@link PaymentVerification#MANUAL} and the
 * database CHECK admits nothing else (Req 9.4, BR7). Append-only like its receipt.
 */
@Entity
@Immutable
@Table(name = "payments")
public class Payment extends TenantOwnedEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "receipt_id", nullable = false, updatable = false)
    private UUID receiptId;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "method", nullable = false, updatable = false)
    private String method;

    @Column(name = "verification", nullable = false, updatable = false)
    private String verification;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Transient
    private boolean fresh = true;

    protected Payment() {
    }

    Payment(UUID societyId, UUID receiptId, BigDecimal amount, PaymentMethod method, OffsetDateTime createdAt) {
        super(societyId);
        if (receiptId == null || amount == null || method == null || createdAt == null) {
            throw new IllegalArgumentException("A payment is incomplete");
        }
        if (amount.signum() <= 0 || !Money.isWholePaisa(amount)) {
            throw new IllegalArgumentException("A payment amount is a positive whole number of paisa");
        }
        this.id = Uuids.v7();
        this.receiptId = receiptId;
        this.amount = amount.setScale(Money.SCALE);
        this.method = method.code();
        this.verification = "manual";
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

    public BigDecimal getAmount() {
        return amount;
    }

    public PaymentMethod getMethod() {
        return PaymentMethod.fromCode(method);
    }

    /** Always {@link PaymentVerification#MANUAL} (Req 9.4, BR7). */
    public PaymentVerification getVerification() {
        return PaymentVerification.MANUAL;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
