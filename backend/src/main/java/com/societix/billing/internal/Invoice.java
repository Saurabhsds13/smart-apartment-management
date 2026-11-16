package com.societix.billing.internal;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.YearMonth;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.societix.billing.api.InvoiceStatus;
import com.societix.common.api.Money;
import com.societix.common.api.Uuids;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import jakarta.persistence.Version;

/**
 * A generated invoice of one flat for one billing period (task 23.2; Req 8.5, 8.6, 8.10, BR11).
 *
 * <p>The billed facts (flat, period, total, rule snapshot) are fixed at creation
 * ({@code updatable = false}); {@code trg_invoices_protect_issued} (V16) enforces the same at the
 * database, so an issued invoice is never recalculated (Req 8.7, BR12). Only the status may change
 * later (payments), under optimistic locking. The version is a wrapper type so a new invoice is
 * persisted, never merged.
 */
@Entity
@Table(name = "invoices")
public class Invoice extends TenantOwnedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "flat_id", nullable = false, updatable = false)
    private UUID flatId;

    /** Calendar month, {@code YYYY-MM}. */
    @Column(name = "billing_period", nullable = false, updatable = false)
    private String billingPeriod;

    @Column(name = "total", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal total;

    @Column(name = "status", nullable = false)
    private String status;

    /** Compact JSON object: applied rule versions and calculation inputs. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "rule_snapshot", nullable = false, updatable = false)
    private String ruleSnapshot;

    @Column(name = "generated_by_user_id", updatable = false)
    private UUID generatedByUserId;

    @Version
    @Column(name = "version", nullable = false)
    private Long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    protected Invoice() {
    }

    Invoice(UUID societyId, UUID flatId, YearMonth billingPeriod, BigDecimal total, String ruleSnapshotJson,
            UUID generatedByUserId, OffsetDateTime createdAt) {
        super(societyId);
        if (flatId == null || billingPeriod == null || total == null || ruleSnapshotJson == null) {
            throw new IllegalArgumentException("An invoice needs a flat, period, total and snapshot");
        }
        if (total.signum() < 0 || !Money.isWholePaisa(total)) {
            throw new IllegalArgumentException("An invoice total is a non-negative whole number of paisa");
        }
        this.id = Uuids.v7();
        this.flatId = flatId;
        this.billingPeriod = billingPeriod.toString();
        this.total = total.setScale(Money.SCALE);
        this.status = InvoiceStatus.ISSUED.code();
        this.ruleSnapshot = ruleSnapshotJson;
        this.generatedByUserId = generatedByUserId;
        this.createdAt = createdAt;
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    /** Payment progress (task 25.1): the only mutation of an issued invoice. */
    void applySettlementStatus(InvoiceStatus newStatus) {
        this.status = newStatus.code();
    }

    @PreUpdate
    void touch() {
        this.updatedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    public UUID getId() {
        return id;
    }

    public UUID getFlatId() {
        return flatId;
    }

    public YearMonth getBillingPeriod() {
        return YearMonth.parse(billingPeriod);
    }

    public BigDecimal getTotal() {
        return total;
    }

    public InvoiceStatus getStatus() {
        return InvoiceStatus.fromCode(status);
    }

    public String getRuleSnapshot() {
        return ruleSnapshot;
    }

    public UUID getGeneratedByUserId() {
        return generatedByUserId;
    }

    public long getVersion() {
        return version == null ? 0L : version;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
