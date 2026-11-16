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
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

/**
 * One append-only row of the {@code payment_ledger}: the auditable journal of every money movement
 * of a flat (task 25.3; Req 9.7, 9.8, 9.10). A ledger row is written in the SAME transaction as the
 * event it records; it is never updated or deleted, so refunds and adjustments are new rows and an
 * issued invoice's billed facts are never rewritten (Req 9.8, BR12).
 *
 * <h2>Sign convention (documented, Req 9.7)</h2>
 * {@link #amount} is SIGNED from the flat's settlement perspective — a positive amount settles dues
 * or adds money/credit for the flat; a negative amount returns or removes it:
 * <ul>
 *   <li>{@code payment}, {@code credit_created}, {@code receipt_allocation},
 *       {@code credit_allocation} — positive;</li>
 *   <li>{@code adjustment} — positive waives/reduces an invoice's outstanding (or adds credit),
 *       negative corrects/increases outstanding (or removes credit); {@link #reason} required;</li>
 *   <li>{@code refund} — negative (unallocated credit returned to the payer; never silently
 *       discarded); {@link #reason} required.</li>
 * </ul>
 * {@link #refId} points at the source row (a receipt, credit entry, receipt/credit allocation or
 * account credit) and is intentionally not a foreign key; the originating table carries the
 * referential guarantee. {@link #invoiceId} is set for allocation and invoice-scoped adjustment
 * rows, {@code null} for flat-level movements (credit creation, refund, credit-level adjustment).
 */
@Entity
@Immutable
@Table(name = "payment_ledger")
public class PaymentLedgerEntry extends TenantOwnedEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    /**
     * Gap-free, DB-assigned insertion order (the {@code seq} IDENTITY column). Read-only here —
     * populated by the database on insert — and used to order the chronological statement so entries
     * written in the same instant keep a stable, insertion-aligned order.
     */
    @Column(name = "seq", insertable = false, updatable = false)
    @org.hibernate.annotations.Generated
    private Long seq;

    @Column(name = "flat_id", nullable = false, updatable = false)
    private UUID flatId;

    @Convert(converter = LedgerEntryTypeConverter.class)
    @Column(name = "entry_type", nullable = false, updatable = false)
    private LedgerEntryType entryType;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "ref_id", updatable = false)
    private UUID refId;

    @Column(name = "invoice_id", updatable = false)
    private UUID invoiceId;

    @Column(name = "reason", updatable = false)
    private String reason;

    @Column(name = "created_by_user_id", nullable = false, updatable = false)
    private UUID createdByUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Transient
    private boolean fresh = true;

    protected PaymentLedgerEntry() {
    }

    PaymentLedgerEntry(UUID societyId, UUID flatId, LedgerEntryType entryType, BigDecimal amount, UUID refId,
            UUID invoiceId, String reason, UUID createdByUserId, OffsetDateTime createdAt) {
        super(societyId);
        if (flatId == null || entryType == null || amount == null || createdByUserId == null || createdAt == null) {
            throw new IllegalArgumentException("A ledger entry is incomplete");
        }
        if (amount.signum() == 0 || !Money.isWholePaisa(amount)) {
            throw new IllegalArgumentException("A ledger amount is a non-zero whole number of paisa");
        }
        boolean explicit = entryType == LedgerEntryType.ADJUSTMENT || entryType == LedgerEntryType.REFUND;
        if (explicit == (reason == null)) {
            throw new IllegalArgumentException("A reason is required for adjustments and refunds only");
        }
        if (entryType == LedgerEntryType.REFUND && invoiceId != null) {
            throw new IllegalArgumentException("A refund does not target an invoice");
        }
        this.id = Uuids.v7();
        this.flatId = flatId;
        this.entryType = entryType;
        this.amount = amount.setScale(Money.SCALE);
        this.refId = refId;
        this.invoiceId = invoiceId;
        this.reason = reason;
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

    public UUID getFlatId() {
        return flatId;
    }

    public Long getSeq() {
        return seq;
    }

    /** Test-only: the in-memory fixture assigns the insertion order the database would (package). */
    void assignSeq(long value) {
        this.seq = value;
    }

    public LedgerEntryType getEntryType() {
        return entryType;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public UUID getRefId() {
        return refId;
    }

    public UUID getInvoiceId() {
        return invoiceId;
    }

    public String getReason() {
        return reason;
    }

    public UUID getCreatedByUserId() {
        return createdByUserId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
