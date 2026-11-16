package com.societix.billing.internal;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import com.societix.billing.api.ComputationType;
import com.societix.billing.api.DiscountType;
import com.societix.common.api.Uuids;
import com.societix.tenancy.api.TenantOwnedEntity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * One effective-dated version of a {@link ChargeRule} (Req 8.2-8.4, RD5, BR11).
 *
 * <p>Append-only: {@link Immutable} and {@code updatable = false} columns mean Hibernate never issues
 * an UPDATE, and {@code trg_charge_rule_versions_immutable} (V13) rejects any UPDATE/DELETE at the
 * database. Changing a rule creates a new instance instead.
 */
@Entity
@Immutable
@Table(name = "charge_rule_versions")
public class ChargeRuleVersion extends TenantOwnedEntity {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "charge_rule_id", nullable = false, updatable = false)
    private UUID chargeRuleId;

    @Column(name = "computation_type", nullable = false, updatable = false)
    private String computationType;

    @Column(name = "amount", nullable = false, updatable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    /** Compact JSON object of rule-type parameters. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "params", nullable = false, updatable = false)
    private String params;

    @Column(name = "effective_from", nullable = false, updatable = false)
    private LocalDate effectiveFrom;

    @Column(name = "discount_type", updatable = false)
    private String discountType;

    @Column(name = "discount_value", updatable = false, precision = 19, scale = 2)
    private BigDecimal discountValue;

    @Column(name = "adjustment_amount", updatable = false, precision = 19, scale = 2)
    private BigDecimal adjustmentAmount;

    @Column(name = "adjustment_reason", updatable = false)
    private String adjustmentReason;

    @Column(name = "created_by_user_id", updatable = false)
    private UUID createdByUserId;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    protected ChargeRuleVersion() {
    }

    ChargeRuleVersion(UUID societyId, UUID chargeRuleId, ComputationType computationType, BigDecimal amount,
                      String paramsJson, LocalDate effectiveFrom, DiscountType discountType,
                      BigDecimal discountValue, BigDecimal adjustmentAmount, String adjustmentReason,
                      UUID createdByUserId) {
        super(societyId);
        this.id = Uuids.v7();
        this.chargeRuleId = chargeRuleId;
        this.computationType = computationType.code();
        this.amount = amount;
        this.params = paramsJson;
        this.effectiveFrom = effectiveFrom;
        this.discountType = discountType == null ? null : discountType.code();
        this.discountValue = discountValue;
        this.adjustmentAmount = adjustmentAmount;
        this.adjustmentReason = adjustmentReason;
        this.createdByUserId = createdByUserId;
        this.createdAt = OffsetDateTime.now(ZoneOffset.UTC);
    }

    public UUID getId() {
        return id;
    }

    public UUID getChargeRuleId() {
        return chargeRuleId;
    }

    public ComputationType getComputationType() {
        return ComputationType.fromCode(computationType);
    }

    public BigDecimal getAmount() {
        return amount;
    }

    public String getParams() {
        return params;
    }

    public LocalDate getEffectiveFrom() {
        return effectiveFrom;
    }

    public DiscountType getDiscountType() {
        return discountType == null ? null : DiscountType.fromCode(discountType);
    }

    public BigDecimal getDiscountValue() {
        return discountValue;
    }

    public BigDecimal getAdjustmentAmount() {
        return adjustmentAmount;
    }

    public String getAdjustmentReason() {
        return adjustmentReason;
    }

    public UUID getCreatedByUserId() {
        return createdByUserId;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }
}
