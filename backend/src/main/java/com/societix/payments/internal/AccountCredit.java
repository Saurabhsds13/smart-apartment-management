package com.societix.payments.internal;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.UUID;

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
import jakarta.persistence.Version;

/**
 * The single running unallocated credit balance of one flat (task 25.2; Req 9.5, 9.6, BR4).
 *
 * <p>Unlike the append-only money tables ({@link Receipt}, {@link ReceiptAllocation},
 * {@link CreditEntry}, {@link CreditAllocation}) this row is <em>mutable</em>: {@link #balance} is
 * the only changing figure. An overpayment ({@link #addCredit}) increases it; an authorized
 * allocation ({@link #allocate}) decreases it. {@link Version} gives optimistic locking of the two
 * concurrent writers; the service additionally row-locks before mutating so a stale write surfaces
 * as a conflict. The balance never goes below zero (CHECK {@code ck_account_credits_balance...}).
 */
@Entity
@Table(name = "account_credits")
public class AccountCredit extends TenantOwnedEntity implements Persistable<UUID> {

    @Id
    @Column(name = "id", nullable = false, updatable = false)
    private UUID id;

    @Column(name = "flat_id", nullable = false, updatable = false)
    private UUID flatId;

    @Column(name = "balance", nullable = false, precision = 19, scale = 2)
    private BigDecimal balance;

    @Version
    @Column(name = "version", nullable = false)
    private long version;

    @Column(name = "created_at", nullable = false, updatable = false)
    private OffsetDateTime createdAt;

    @Column(name = "updated_at", nullable = false)
    private OffsetDateTime updatedAt;

    @Transient
    private boolean fresh = true;

    protected AccountCredit() {
    }

    AccountCredit(UUID societyId, UUID flatId, OffsetDateTime createdAt) {
        super(societyId);
        if (flatId == null || createdAt == null) {
            throw new IllegalArgumentException("An account credit is incomplete");
        }
        this.id = Uuids.v7();
        this.flatId = flatId;
        this.balance = Money.ZERO;
        this.createdAt = createdAt;
        this.updatedAt = createdAt;
    }

    @PostLoad
    @PostPersist
    void markStored() {
        this.fresh = false;
    }

    /** Adds overpayment excess to the balance (Req 9.5). {@code amount} is positive whole paisa. */
    void addCredit(BigDecimal amount) {
        requirePositive(amount);
        this.balance = this.balance.add(amount).setScale(Money.SCALE);
    }

    /**
     * Reduces the balance by an allocated {@code amount} (Req 9.6); never below zero.
     *
     * @throws IllegalArgumentException if {@code amount} is not positive whole paisa or exceeds the
     *                                  balance (the service must never ask for more than is held)
     */
    void allocate(BigDecimal amount) {
        requirePositive(amount);
        BigDecimal next = this.balance.subtract(amount);
        if (next.signum() < 0) {
            throw new IllegalArgumentException("A credit allocation cannot exceed the balance");
        }
        this.balance = next.setScale(Money.SCALE);
    }

    private static void requirePositive(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0 || !Money.isWholePaisa(amount)) {
            throw new IllegalArgumentException("A credit amount is a positive whole number of paisa");
        }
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

    public BigDecimal getBalance() {
        return balance;
    }

    public long getVersion() {
        return version;
    }

    public OffsetDateTime getCreatedAt() {
        return createdAt;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }
}
