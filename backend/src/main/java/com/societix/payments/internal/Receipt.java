package com.societix.payments.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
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
 * A recorded payment event of one flat (task 25.1; Req 9.1, 9.9, BR3). Append-only: {@link Immutable}
 * and {@code trg_receipts_immutable} (V20) reject UPDATE/DELETE. The amount is a strictly positive
 * whole number of paisa; the external reference is stored trimmed and is unique per Society,
 * case-insensitively ({@code ux_receipts_society_reference}).
 */
@Entity
@Immutable
@Table(name = "receipts")
public class Receipt extends TenantOwnedEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "flat_id", nullable = false, updatable = false)
    private UUID flatId;

    @Column(name = "external_reference", nullable = false, updatable = false)
    private String externalReference;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "received_on", nullable = false, updatable = false)
    private LocalDate receivedOn;

    @Column(name = "notes", updatable = false)
    private String notes;

    @Column(name = "recorded_by_user_id", nullable = false, updatable = false)
    private UUID recordedByUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Transient
    private boolean fresh = true;

    protected Receipt() {
    }

    Receipt(UUID societyId, UUID flatId, String externalReference, BigDecimal amount, LocalDate receivedOn,
            String notes, UUID recordedByUserId, OffsetDateTime createdAt) {
        super(societyId);
        if (flatId == null || externalReference == null || amount == null || receivedOn == null
                || recordedByUserId == null || createdAt == null) {
            throw new IllegalArgumentException("A receipt is incomplete");
        }
        if (amount.signum() <= 0 || !Money.isWholePaisa(amount)) {
            throw new IllegalArgumentException("A receipt amount is a positive whole number of paisa");
        }
        this.id = Uuids.v7();
        this.flatId = flatId;
        this.externalReference = externalReference;
        this.amount = amount.setScale(Money.SCALE);
        this.receivedOn = receivedOn;
        this.notes = notes;
        this.recordedByUserId = recordedByUserId;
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

    public UUID getFlatId() {
        return flatId;
    }

    public String getExternalReference() {
        return externalReference;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public LocalDate getReceivedOn() {
        return receivedOn;
    }

    public String getNotes() {
        return notes;
    }

    public UUID getRecordedByUserId() {
        return recordedByUserId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
