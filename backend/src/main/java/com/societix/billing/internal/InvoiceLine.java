package com.societix.billing.internal;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

import com.societix.billing.api.InvoiceLineType;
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
 * One charge line of an {@link Invoice} (task 23.2; Req 8.6, 8.10, 22.5). The amount is a
 * non-negative whole-paisa magnitude; {@link InvoiceLineType} gives its direction in the total.
 *
 * <p>Append-only: {@link Immutable}, and {@code trg_invoice_lines_immutable} (V16) rejects UPDATE and
 * DELETE. Implements {@link Persistable} so a new line (assigned UUIDv7 id) is persisted directly
 * rather than merged.
 */
@Entity
@Immutable
@Table(name = "invoice_lines")
public class InvoiceLine extends TenantOwnedEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "invoice_id", nullable = false, updatable = false)
    private UUID invoiceId;

    @Column(name = "line_no", nullable = false, updatable = false)
    private int lineNo;

    @Column(name = "line_type", nullable = false, updatable = false)
    private String lineType;

    @Column(name = "description", nullable = false, updatable = false)
    private String description;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(name = "rule_version_id", nullable = false, updatable = false)
    private UUID ruleVersionId;

    /** Compact JSON object: the inputs this line was computed from. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "calc_input", nullable = false, updatable = false)
    private String calcInput;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Transient
    private boolean fresh = true;

    protected InvoiceLine() {
    }

    InvoiceLine(UUID societyId, UUID invoiceId, int lineNo, InvoiceLineType lineType, String description,
                BigDecimal amount, UUID ruleVersionId, String calcInputJson) {
        super(societyId);
        if (invoiceId == null || lineType == null || description == null || amount == null
                || ruleVersionId == null || calcInputJson == null || lineNo < 1) {
            throw new IllegalArgumentException("An invoice line is incomplete");
        }
        if (amount.signum() < 0 || !Money.isWholePaisa(amount)) {
            throw new IllegalArgumentException("A line amount is a non-negative whole number of paisa");
        }
        this.id = Uuids.v7();
        this.invoiceId = invoiceId;
        this.lineNo = lineNo;
        this.lineType = lineType.code();
        this.description = description;
        this.amount = amount.setScale(Money.SCALE);
        this.ruleVersionId = ruleVersionId;
        this.calcInput = calcInputJson;
        this.createdAt = OffsetDateTime.now(ZoneOffset.UTC);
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

    public UUID getInvoiceId() {
        return invoiceId;
    }

    public int getLineNo() {
        return lineNo;
    }

    public InvoiceLineType getLineType() {
        return InvoiceLineType.fromCode(lineType);
    }

    public String getDescription() {
        return description;
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public UUID getRuleVersionId() {
        return ruleVersionId;
    }

    public String getCalcInput() {
        return calcInput;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
